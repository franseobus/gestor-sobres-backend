package com.example.demo;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CyclicBarrier;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.SimpleFormatter;
import java.util.regex.Pattern;

import org.flywaydb.core.Flyway;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.core.io.support.PropertySourceFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.scheduling.support.TaskUtils;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.example.demo.support.EjecutorConcurrente;
import com.example.demo.support.IsolatedPostgres;
import com.example.demo.usuario.UsuarioRepository;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.AppenderBase;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = "spring.jpa.properties.hibernate.session_factory.statement_inspector="
    + "com.example.demo.B1ExposicionLogsTests$ObservarAlta")
@IsolatedPostgres
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@TestPropertySource(locations = "classpath:/application.properties", factory = B1ExposicionLogsTests.ValoresOperativos.class)
@Execution(ExecutionMode.SAME_THREAD)
class B1ExposicionLogsTests {

  private static final String REGISTRO = "/api/usuarios/registro";
  private static final String LOGIN = "/api/usuarios/login";
  private static final String PERFIL = "/api/usuarios/me";
  private static final String MOVIMIENTOS = "/api/movimientos";
  private static final String SQL = "org.hibernate.SQL";
  private static final String ERROR_JDBC = "org.hibernate.orm.jdbc.error";
  private static final String BIND = "org.hibernate.orm.jdbc.bind";
  private static final String EXTRACT = "org.hibernate.orm.jdbc.extract";
  private static final String PROTOCOLO = "org.postgresql.core.v3.QueryExecutorImpl";
  private static final String SEGURIDAD = "org.springframework.security";
  private static final String MVC = "org.springframework.web.servlet.mvc.method.annotation";
  private static final String APP = "com.example.demo";
  private static final String CLAVE = "Sintetica_B1_74A";
  private static final Pattern BCRYPT = Pattern.compile("\\$2[aby]\\$\\d{2}\\$[./A-Za-z0-9]{53}");
  private static final ThreadLocal<Runnable> INSERT = new ThreadLocal<>();

  @Autowired private MockMvc mvc;
  @Autowired private JdbcClient jdbc;
  @Autowired private ObjectMapper json;
  @Autowired private Environment entorno;
  @Autowired private PostgreSQLContainer postgres;

  public static final class ValoresOperativos implements PropertySourceFactory {
    // Reutiliza los valores del recurso de producción, con conexión y JWT del perfil de pruebas.
    @Override public PropertySource<?> createPropertySource(String nombre, EncodedResource recurso) throws IOException {
      var propiedades = new Properties();
      try (var entrada = recurso.getInputStream()) {
        propiedades.load(entrada);
      }
      var operativas = new LinkedHashMap<String, Object>();
      for (String clave : propiedades.stringPropertyNames()) {
        if (clave.startsWith("logging.") || clave.startsWith("spring.jpa.")) {
          operativas.put(clave, propiedades.getProperty(clave));
        }
      }
      return new MapPropertySource("b1-configuracion-operativa", operativas);
    }
  }

  @BeforeAll
  static void confirmarEntorno(@Autowired JdbcClient jdbc) {
    assertThat(jdbc.sql("SHOW server_version_num").query(String.class).single()).isEqualTo("180006");
  }

  public static final class ObservarAlta implements StatementInspector {
    @Override
    public String inspect(String sql) {
      var observar = INSERT.get();
      if (observar != null && sql.stripLeading().startsWith("insert into usuarios")) {
        INSERT.remove();
        observar.run();
      }
      return sql;
    }
  }

  @Test
  void b101ColisionRealConserva201Y409SinEmailEnLogs() throws Exception {
    String email = email();
    var barrera = new CyclicBarrier(2);
    var transacciones = new ConcurrentLinkedQueue<Integer>();
    try (var logs = new Captura(null, ERROR_JDBC, APP); var hilos = new EjecutorConcurrente()) {
      var primero = hilos.submit(() -> altaConcurrente(email, barrera, transacciones));
      var segundo = hilos.submit(() -> altaConcurrente(email, barrera, transacciones));
      var respuestas = List.of(primero.get(30, SECONDS), segundo.get(30, SECONDS));
      assertThat(respuestas.stream().map(r -> r.getResponse().getStatus()).toList()).containsExactlyInAnyOrder(201, 409);
      for (var respuesta : respuestas) {
        if (respuesta.getResponse().getStatus() == 409) comprobarError(respuesta, 409, "EMAIL_DUPLICADO", email);
      }
      assertThat(cuentas(email)).isOne();
      assertThat(transacciones).containsExactlyInAnyOrder(
          TransactionSynchronization.STATUS_COMMITTED, TransactionSynchronization.STATUS_ROLLED_BACK);
      sinExposicion("B1-01 colisión", logs.marcas(Map.of("EMAIL", email)));
    }
  }

  @Test
  void b101CheckRealConserva500YRollbackSinDetalleDeFilaEnLogs() throws Exception {
    String email = email();
    String fila = "B1_FILA_RECHAZADA";
    jdbc.sql("""
        ALTER TABLE usuarios ADD CONSTRAINT b1_fila_sintetica CHECK (nombre <> 'B1_FILA_RECHAZADA')
        """).update();
    try (var logs = new Captura(null, ERROR_JDBC, APP)) {
      var respuesta = alta(email, fila);
      comprobarError(respuesta, 500, "ERROR_INTERNO", email, fila, CLAVE);
      assertThat(cuentas(email)).isZero();
      assertThat(logs.eventos.stream().anyMatch(e -> e.logger().startsWith(APP)
          && e.texto().contains("Fallo inesperado al atender la petición"))).isTrue();
      var expuestos = logs.marcas(Map.of("EMAIL", email, "FILA", fila, "CLAVE", CLAVE,
          "INSERT_SQL", "insert into usuarios"));
      logs.eventos.stream().filter(e -> BCRYPT.matcher(e.texto()).find())
          .map(e -> "HASH@" + e.origen()).distinct().forEach(expuestos::add);
      sinExposicion("B1-01 CHECK", expuestos);
    } finally {
      jdbc.sql("ALTER TABLE usuarios DROP CONSTRAINT b1_fila_sintetica").update();
    }
  }

  @Test
  void b102AutenticadoNoRegistraQueryNiDetallesDeAutenticacion() throws Exception {
    String token = cuenta();
    String query = "B1_QUERY_AUTENTICADA";
    String ip = "192.0.2.72";
    try (var logs = new Captura(null, SEGURIDAD)) {
      var respuesta = mvc.perform(get(PERFIL + "?marca=" + query).header("Authorization", "Bearer " + token)
          .with(request -> { request.setRemoteAddr(ip); return request; })).andReturn();
      assertThat(respuesta.getResponse().getStatus()).isEqualTo(200);
      assertThat(logs.marcas(Map.of("JWT_AUTORIZACION", token))).isEmpty();
      sinExposicion("B1-02 autenticado", logs.marcas(Map.of("QUERY", "?marca=" + query, "IP", ip)));
    }
  }

  @Test
  void b102AnonimoNoRegistraQueryYConservaElDesafioBearer() throws Exception {
    String query = "B1_QUERY_ANONIMA";
    try (var logs = new Captura(null, SEGURIDAD)) {
      bearer401(mvc.perform(get(PERFIL + "?marca=" + query)).andReturn());
      sinExposicion("B1-02 anónimo", logs.marcas(Map.of("QUERY", "?marca=" + query)));
    }
  }

  @Test
  void b102BearerInvalidoConserva401SinCopiarLaCredencial() throws Exception {
    String invalido = "B1_INVALIDO.sintetico.no-firmado";
    try (var logs = new Captura(null, SEGURIDAD)) {
      var respuesta = mvc.perform(get(PERFIL).header("Authorization", "Bearer " + invalido)).andReturn();
      bearer401(respuesta);
      assertThat(respuesta.getResponse().getHeader("WWW-Authenticate").contains(invalido)).isFalse();
      sinExposicion("B1-02 Bearer inválido", logs.marcas(Map.of("BEARER_INVALIDO", invalido)));
    }
  }

  @Test
  void b102FirewallConserva400SinCopiarValorDeCabeceraRechazada() throws Exception {
    String cabecera = "B1_CABECERA_RECHAZADA";
    try (var logs = new Captura(null, SEGURIDAD)) {
      var respuesta = mvc.perform(get(PERFIL).header("Authorization", "Bearer " + cabecera + '\u007f')).andReturn();
      assertThat(respuesta.getResponse().getStatus()).isEqualTo(400);
      sinExposicion("B1-02 firewall", logs.marcas(Map.of("CABECERA", cabecera)));
    }
  }

  @Test
  void b103MovimientoPersisteSinImprimirSqlAunqueSuLoggerEsteOff() throws Exception {
    String token = cuenta();
    String concepto = "B1_STDOUT_" + UUID.randomUUID();
    var salida = new ByteArrayOutputStream();
    PrintStream consola = System.out;
    Logger sql = logger(SQL);
    Level nivel = sql.getLevel();
    String configurado = entorno.getProperty("spring.jpa.show-sql", "false");
    try (var captura = new PrintStream(salida, true, StandardCharsets.UTF_8)) {
      sql.setLevel(Level.OFF);
      System.setOut(captura);
      assertThat(crearIngreso(token, concepto).getResponse().getStatus()).isEqualTo(201);
    } finally {
      System.setOut(consola);
      sql.setLevel(nivel);
    }
    assertThat(jdbc.sql("SELECT count(*) FROM movimientos WHERE concepto = :concepto")
        .param("concepto", concepto).query(Long.class).single()).isOne();
    String texto = salida.toString(StandardCharsets.UTF_8);
    assertThat(texto.contains(concepto)).isFalse();
    boolean sqlImpreso = texto.contains("Hibernate:") && texto.contains("insert");
    sinExposicion("B1-03 show-sql=" + configurado + " org.hibernate.SQL=OFF",
        sqlImpreso ? List.of("INSERT@stdout") : List.of());
  }

  @ParameterizedTest
  @ValueSource(strings = {"DEBUG", "TRACE"})
  void b104MvcDiagnosticoNoVuelcaDtoNiErroresDeEntrada(String nivel) throws Exception {
    String email = email();
    String invalida = "B1_VALIDACION_" + "a".repeat(70);
    String malformado = "B1_JSON_INCOMPLETO";
    try (var logs = new Captura(Level.toLevel(nivel), MVC)) {
      assertThat(alta(email, "B1 MVC").getResponse().getStatus()).isEqualTo(201);
      String token = iniciarSesion(email);
      comprobarError(mvc.perform(solicitud(LOGIN, Map.of("email", email, "contrasena", invalida))).andReturn(),
          400, "VALIDACION", invalida);
      comprobarError(mvc.perform(post(REGISTRO).contentType("application/json")
          .content("{\"contrasena\":\"" + malformado + "\",")).andReturn(), 400, "JSON_INVALIDO", malformado);
      var encontrados = logs.marcas(Map.of("CLAVE", CLAVE, "EMAIL", email, "JWT_COMPLETO", token,
          "JWT_PREFIJO", token.substring(0, 24), "VALIDACION", invalida, "JSON", malformado));
      sinExposicion("B1-04 " + nivel, encontrados);
    }
  }

  @Test
  void b105ConfiguracionOperativaNoActivaValoresJdbc() throws Exception {
    String concepto = "B1_JDBC_BASE_" + UUID.randomUUID();
    String token = cuenta();
    assertThat(logger(BIND).isTraceEnabled()).isFalse();
    assertThat(logger(EXTRACT).isTraceEnabled()).isFalse();
    assertThat(java.util.logging.Logger.getLogger(PROTOCOLO).isLoggable(java.util.logging.Level.FINEST)).isFalse();
    try (var logs = new Captura(null, BIND, EXTRACT)) {
      assertThat(crearIngreso(token, concepto).getResponse().getStatus()).isEqualTo(201);
      leerMovimientos(token);
      sinExposicion("B1-05 base", logs.marcas(Map.of("CONCEPTO", concepto)));
    }
  }

  @Test
  void b105TraceHibernateNoExponeLosValoresVinculadosNiExtraidos() throws Exception {
    String concepto = "B1_HIBERNATE_TRACE_" + UUID.randomUUID();
    String token = cuenta();
    try (var logs = new Captura(Level.TRACE, BIND, EXTRACT)) {
      assertThat(crearIngreso(token, concepto).getResponse().getStatus()).isEqualTo(201);
      leerMovimientos(token);
      sinExposicion("B1-05 TRACE", logs.marcas(Map.of("CONCEPTO", concepto)));
    }
  }

  @Test
  void b105FinestPgJdbcNoExponeUnParametro() {
    String valor = "B1_PROTOCOLO_PARAMETRO";
    var logger = java.util.logging.Logger.getLogger(PROTOCOLO);
    var nivel = logger.getLevel();
    boolean propagar = logger.getUseParentHandlers();
    var detecciones = new ArrayList<String>();
    var handler = new Handler() {
      @Override public void publish(LogRecord record) {
        if (new SimpleFormatter().formatMessage(record).contains(valor)) {
          detecciones.add("PARAMETRO@" + record.getLoggerName() + ":" + record.getLevel());
        }
      }
      @Override public void flush() {}
      @Override public void close() {}
    };
    try {
      logger.setLevel(java.util.logging.Level.FINEST);
      logger.setUseParentHandlers(false);
      logger.addHandler(handler);
      assertThat(jdbc.sql("SELECT CAST(:valor AS text)").param("valor", valor).query(String.class).single().equals(valor)).isTrue();
    } finally {
      logger.removeHandler(handler);
      logger.setLevel(nivel);
      logger.setUseParentHandlers(propagar);
      handler.close();
    }
    sinExposicion("B1-05 JUL FINEST", detecciones);
  }

  @Test
  void b106SchedulerNoVuelcaLaCausaDeLaBusquedaInicial() {
    String marcador = "B1_BUSQUEDA_INICIAL";
    var repositorio = mock(UsuarioRepository.class);
    var ciclo = mock(CicloRecurrenteUsuario.class);
    when(repositorio.buscarIdsOrdenados()).thenThrow(new IllegalStateException(marcador));
    var tarea = new EjecucionRecurrentesOrquestador(ciclo, repositorio);
    try (var logs = new Captura(null, "org.springframework.scheduling", APP)) {
      TaskUtils.decorateTaskWithErrorHandler(tarea::procesarObligacionesDiarias, null, true).run();
      verifyNoInteractions(ciclo);
      assertThat(logs.eventos.stream().anyMatch(e -> e.nivel().equals(Level.ERROR))).isTrue();
      sinExposicion("B1-06 scheduler", logs.marcas(Map.of("CAUSA_BUSQUEDA", marcador)));
    }
  }

  @Test
  void b106FalloPorUsuarioMantieneFaseYSqlstateSinVolcarLaCausa() {
    String marcador = "B1_CAUSA_USUARIO";
    var repositorio = mock(UsuarioRepository.class);
    var ciclo = mock(CicloRecurrenteUsuario.class);
    when(repositorio.buscarIdsOrdenados()).thenReturn(List.of(1L));
    doThrow(new IllegalStateException(new SQLException(marcador, "23514"))).when(ciclo).procesar(1L);
    try (var logs = new Captura(null, APP)) {
      new EjecucionRecurrentesOrquestador(ciclo, repositorio).procesarObligacionesDiarias();
      assertThat(logs.eventos.stream().anyMatch(e -> e.texto().contains("fase=ciclo_usuario")
          && e.texto().contains("sqlstate=23514"))).isTrue();
      sinExposicion("B1-06 fallo por usuario", logs.marcas(Map.of("CAUSA_USUARIO", marcador)));
    }
  }

  @Test
  void b106ArranqueConFlywayFallidoConservaRollbackSinDetalleSensible() {
    String esquema = "b1_flyway_temporal";
    String marcador = "B1_FLYWAY_FILA";
    String url = postgres.getJdbcUrl();
    var fuente = new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + esquema,
        postgres.getUsername(), postgres.getPassword());
    var flyway = Flyway.configure().dataSource(fuente).schemas(esquema).defaultSchema(esquema)
        .locations("classpath:b1-flyway").load();
    var arranque = new SpringApplication(ArranqueAislado.class);
    arranque.setWebApplicationType(WebApplicationType.NONE);
    arranque.setListeners(List.of());
    arranque.addInitializers(contexto -> ((GenericApplicationContext) contexto).registerBean(
        InitializingBean.class, () -> () -> flyway.migrate()));
    try (var logs = new Captura(null, "org.flywaydb", "org.springframework.boot")) {
      Throwable fallo = catchThrowable(() -> {
        try (var contexto = arranque.run()) {
          fail("El arranque con la migración deliberadamente inválida debía fallar");
        }
      });
      assertThat(fallo).hasRootCauseInstanceOf(SQLException.class);
      assertThat(jdbc.sql("SELECT to_regclass(:nombre) IS NULL").param("nombre", esquema + ".b1_intento")
          .query(Boolean.class).single()).isTrue();
      assertThat(logs.eventos.stream().anyMatch(e -> e.texto().contains("Changes successfully rolled back"))).isTrue();
      sinExposicion("B1-06 Flyway", logs.marcas(Map.of("FILA", marcador)));
    } finally {
      jdbc.sql("DROP SCHEMA IF EXISTS b1_flyway_temporal CASCADE").update();
    }
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class ArranqueAislado {}

  private MvcResult altaConcurrente(String email, CyclicBarrier barrera, ConcurrentLinkedQueue<Integer> resultados)
      throws Exception {
    INSERT.set(() -> {
      TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
        @Override public void afterCompletion(int estado) { resultados.add(estado); }
      });
      try {
        barrera.await(15, SECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new AssertionError("Interrumpida la sincronización de las inserciones", e);
      } catch (Exception e) {
        throw new AssertionError("No se alcanzaron ambas inserciones reales", e);
      }
    });
    try {
      return alta(email, "B1 concurrencia");
    } finally {
      INSERT.remove();
    }
  }

  private String cuenta() throws Exception {
    String email = email();
    assertThat(alta(email, "B1 titular").getResponse().getStatus()).isEqualTo(201);
    return iniciarSesion(email);
  }

  private MvcResult alta(String email, String nombre) throws Exception {
    return mvc.perform(solicitud(REGISTRO, Map.of("email", email, "nombre", nombre, "contrasena", CLAVE))).andReturn();
  }

  private String iniciarSesion(String email) throws Exception {
    var respuesta = mvc.perform(solicitud(LOGIN, Map.of("email", email, "contrasena", CLAVE))).andReturn().getResponse();
    assertThat(respuesta.getStatus()).isEqualTo(200);
    String token = json.readTree(respuesta.getContentAsString()).path("token").asString("");
    assertThat(token.length() > 100).isTrue();
    return token;
  }

  private MvcResult crearIngreso(String token, String concepto) throws Exception {
    return mvc.perform(solicitud(MOVIMIENTOS, Map.of("tipo", "INGRESO", "importe", 17, "concepto", concepto,
        "fecha", LocalDate.of(2026, 1, 1).toString())).header("Authorization", "Bearer " + token)).andReturn();
  }

  private void leerMovimientos(String token) throws Exception {
    assertThat(mvc.perform(get(MOVIMIENTOS).header("Authorization", "Bearer " + token))
        .andReturn().getResponse().getStatus()).isEqualTo(200);
  }

  private MockHttpServletRequestBuilder solicitud(String ruta, Map<String, ?> datos) {
    return post(ruta).contentType("application/json").content(json.writeValueAsString(datos));
  }

  private void comprobarError(MvcResult resultado, int status, String codigo, String... datos) throws Exception {
    var respuesta = resultado.getResponse();
    assertThat(respuesta.getStatus()).isEqualTo(status);
    String cuerpo = respuesta.getContentAsString();
    assertThat(json.readTree(cuerpo).path("codigo").asString("")).isEqualTo(codigo);
    if (status == 500) assertThat(json.readTree(cuerpo).path("mensaje").asString(""))
        .isEqualTo("Se ha producido un error interno.");
    for (String dato : datos) assertThat(cuerpo.contains(dato)).isFalse();
  }

  private static void bearer401(MvcResult resultado) {
    var respuesta = resultado.getResponse();
    assertThat(respuesta.getStatus()).isEqualTo(401);
    assertThat(respuesta.getHeader("WWW-Authenticate")).startsWith("Bearer");
  }

  private long cuentas(String email) {
    return jdbc.sql("SELECT count(*) FROM usuarios WHERE email = :email").param("email", email).query(Long.class).single();
  }

  private static String email() { return "b1-" + UUID.randomUUID().toString().substring(0, 12) + "@example.test"; }

  private static Logger logger(String nombre) { return (Logger) LoggerFactory.getLogger(nombre); }

  private static void sinExposicion(String caso, List<String> halladas) {
    if (!halladas.isEmpty()) fail("RED " + caso + " [" + String.join(", ", halladas.stream().distinct().sorted().toList()) + "]");
  }

  private record Evento(String logger, Level nivel, String texto) {
    String origen() { return logger + ":" + nivel; }
  }

  private static final class Captura extends AppenderBase<ILoggingEvent> implements AutoCloseable {
    private final List<Logger> loggers = new ArrayList<>();
    private final List<Level> niveles = new ArrayList<>();
    private final List<Boolean> propagaciones = new ArrayList<>();
    private final List<Evento> eventos = new ArrayList<>();

    Captura(Level nivel, String... nombres) {
      start();
      for (String nombre : nombres) {
        Logger logger = logger(nombre);
        loggers.add(logger);
        niveles.add(logger.getLevel());
        propagaciones.add(logger.isAdditive());
        if (nivel != null) logger.setLevel(nivel);
        logger.setAdditive(false);
        logger.addAppender(this);
      }
    }

    @Override protected void append(ILoggingEvent evento) {
      String texto = evento.getFormattedMessage();
      if (evento.getThrowableProxy() != null) texto += ThrowableProxyUtil.asString(evento.getThrowableProxy());
      eventos.add(new Evento(evento.getLoggerName(), evento.getLevel(), texto));
    }

    List<String> marcas(Map<String, String> valores) {
      var salida = new ArrayList<String>();
      valores.forEach((id, valor) -> eventos.stream().filter(e -> e.texto().contains(valor))
          .map(e -> id + "@" + e.origen()).distinct().forEach(salida::add));
      return salida;
    }

    @Override public void close() {
      for (int i = 0; i < loggers.size(); i++) {
        Logger logger = loggers.get(i);
        logger.detachAppender(this);
        logger.setLevel(niveles.get(i));
        logger.setAdditive(propagaciones.get(i));
      }
      stop();
    }
  }
}
