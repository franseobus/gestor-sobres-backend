package com.example.demo.rendimiento;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import javax.sql.DataSource;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.datasource.DelegatingDataSource;

/**
 * Cuenta en execute*, de modo que preparar una sentencia no equivale a ejecutarla.
 * Un CTE con escritura y SELECT final se clasifica como lectura por su sentencia exterior.
 * Quedan fuera prepareCall, el acceso mediante conexiones sin proxy obtenidas por unwrap
 * y las ejecuciones que fallen antes de notificar al observador.
 */
final class MedidorSql {
  private static final ThreadLocal<Consumer<Sentencia>> OBSERVADOR = new ThreadLocal<>();
  private static final Pattern TOKENS = Pattern.compile(
      "(?s)/\\*.*?\\*/|--[^\\r\\n]*|'(?:''|[^'])*'|\"(?:\"\"|[^\"])*\"|[()]|[a-z_]+", Pattern.CASE_INSENSITIVE);
  private static final Pattern SECUENCIA = Pattern.compile("\\b(?:nextval|currval|setval)\\s*\\(");
  private static final Pattern DATOS_FINANCIEROS = Pattern.compile(
      "\\b(?:movimientos_presupuesto|movimientos|sobres|usuarios)\\b");
  private static final Pattern HISTORIAL_FINANCIERO = Pattern.compile("\\b(?:movimientos_presupuesto|movimientos)\\b");

  enum Tipo { LECTURA, ESCRITURA, SECUENCIA, AUXILIAR }

  record Sentencia(String sql, Tipo tipo) {
    boolean consultaFinanciera() {
      return tipo == Tipo.LECTURA && DATOS_FINANCIEROS.matcher(sql).find();
    }

    boolean leeHistorialFinanciero() {
      return tipo == Tipo.LECTURA && HISTORIAL_FINANCIERO.matcher(sql).find();
    }
  }

  record Medicion<T>(T resultado, List<Sentencia> sentencias) {
    long contar(Tipo tipo) {
      return sentencias.stream().filter(s -> s.tipo() == tipo).count();
    }

    long consultasFinancieras() {
      return sentencias.stream().filter(Sentencia::consultaFinanciera).count();
    }

    String totales() {
      return "lecturas=%d escrituras=%d secuencias=%d auxiliares=%d".formatted(
          contar(Tipo.LECTURA), contar(Tipo.ESCRITURA), contar(Tipo.SECUENCIA), contar(Tipo.AUXILIAR));
    }
  }

  static <T> Medicion<T> medir(Supplier<T> operacion) {
    var consultas = new ArrayList<Sentencia>();
    T resultado = observar(operacion, consultas::add);
    return new Medicion<>(resultado, List.copyOf(consultas));
  }

  static <T> T observar(Supplier<T> operacion, Consumer<Sentencia> observador) {
    var previo = OBSERVADOR.get();
    OBSERVADOR.set(observador);
    try {
      return operacion.get();
    } finally {
      if (previo == null) OBSERVADOR.remove();
      else OBSERVADOR.set(previo);
    }
  }

  private static Sentencia clasificar(String original) {
    String sql = original.toLowerCase(Locale.ROOT);
    var tokens = TOKENS.matcher(sql);
    int profundidad = 0;
    while (tokens.find()) {
      switch (tokens.group()) {
        case "(" -> profundidad++;
        case ")" -> profundidad--;
        case "select", "values", "table" -> {
          if (profundidad == 0) {
            boolean secuencia = SECUENCIA.matcher(sql).find() && !DATOS_FINANCIEROS.matcher(sql).find()
                && !sql.contains(" from ");
            return new Sentencia(sql, secuencia ? Tipo.SECUENCIA : Tipo.LECTURA);
          }
        }
        case "insert", "update", "delete", "merge" -> {
          if (profundidad == 0) return new Sentencia(sql, Tipo.ESCRITURA);
        }
        case "begin", "commit", "rollback", "savepoint", "release", "show", "set", "reset", "explain",
             "create", "alter", "drop", "truncate", "analyze", "lock" -> {
          if (profundidad == 0) return new Sentencia(sql, Tipo.AUXILIAR);
        }
        default -> { }
      }
    }
    return new Sentencia(sql, Tipo.AUXILIAR);
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class Configuracion {
    @Bean
    static BeanPostProcessor instrumentarDataSource() {
      return new BeanPostProcessor() {
        @Override
        public Object postProcessAfterInitialization(Object bean, String nombre) {
          return "dataSource".equals(nombre) && bean instanceof DataSource datos
              ? new FuenteObservada(datos) : bean;
        }
      };
    }
  }

  private static final class FuenteObservada extends DelegatingDataSource {
    FuenteObservada(DataSource datos) {
      super(datos);
    }

    @Override
    public Connection getConnection() throws SQLException {
      return observarConexion(super.getConnection());
    }

    @Override
    public Connection getConnection(String usuario, String clave) throws SQLException {
      return observarConexion(super.getConnection(usuario, clave));
    }
  }

  private static Connection observarConexion(Connection conexion) {
    return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
        new Class<?>[]{Connection.class}, (proxy, metodo, args) -> {
          Object respuesta = invocar(conexion, metodo, args);
          if (metodo.getName().equals("prepareStatement")) {
            return observarSentencia((PreparedStatement) respuesta, PreparedStatement.class, (String) args[0]);
          }
          if (metodo.getName().equals("createStatement")) {
            return observarSentencia((Statement) respuesta, Statement.class, null);
          }
          return respuesta;
        });
  }

  private static Object observarSentencia(Statement sentencia, Class<?> tipo, String sqlPreparado) {
    List<String> lote = new ArrayList<>();
    return Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo}, (proxy, metodo, args) -> {
      String nombre = metodo.getName();
      String sql = args != null && args.length > 0 && args[0] instanceof String texto ? texto : sqlPreparado;
      Object respuesta = invocar(sentencia, metodo, args);
      var observador = OBSERVADOR.get();
      switch (nombre) {
        case "addBatch" -> lote.add(sql);
        case "clearBatch" -> lote.clear();
        case "executeBatch", "executeLargeBatch" -> {
          if (observador != null) lote.forEach(comando -> observador.accept(clasificar(comando)));
          lote.clear();
        }
        case "execute", "executeQuery", "executeUpdate", "executeLargeUpdate" -> {
          if (observador != null) observador.accept(clasificar(sql));
        }
        default -> { }
      }
      return respuesta;
    });
  }

  private static Object invocar(Object objeto, Method metodo, Object[] args) throws Throwable {
    try {
      return metodo.invoke(objeto, args);
    } catch (InvocationTargetException ex) {
      throw ex.getCause();
    }
  }
}
