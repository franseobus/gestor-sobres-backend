package com.example.demo.exception;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.aopalliance.intercept.MethodInterceptor;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.demo.support.IsolatedPostgres;
import com.example.demo.usuario.UsuarioRepository;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.address=127.0.0.1",
    "spring.jpa.properties.hibernate.session_factory.statement_inspector=com.example.demo.exception.ErroresHttpTests$InsercionObservada"
})
@IsolatedPostgres
@Import(ErroresHttpTests.InstrumentacionRegistro.class)
public class ErroresHttpTests {
  private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
  private static final String REGISTRO = "/api/usuarios/registro";
  private static final String LOGIN = "/api/usuarios/login";
  private static final String MOVIMIENTOS = "/api/movimientos";
  private static final String CLAVE = "clave-sintetica-m7";
  private static final ThreadLocal<Runnable> OBSERVAR_INSERT = new ThreadLocal<>();
  private static final Map<String, MethodInterceptor> OBSERVAR_EMAIL = new ConcurrentHashMap<>();

  @LocalServerPort private int puerto;
  @Autowired private JdbcClient jdbc;
  @Autowired private ObjectMapper json;
  @Autowired private PlatformTransactionManager transactions;

  @TestConfiguration(proxyBeanMethods = false)
  static class InstrumentacionRegistro {
    @Bean
    static BeanPostProcessor observarRepositorio() {
      return new BeanPostProcessor() {
        @Override
        public Object postProcessAfterInitialization(Object bean, String nombre) {
          if (!(bean instanceof UsuarioRepository)) return bean;
          var proxy = new ProxyFactory(bean);
          proxy.addAdvice((MethodInterceptor) invocacion -> {
            if (invocacion.getMethod().getName().equals("existsByEmail")) {
              var observador = OBSERVAR_EMAIL.get(invocacion.getArguments()[0]);
              if (observador != null) return observador.invoke(invocacion);
            }
            return invocacion.proceed();
          });
          return proxy.getProxy();
        }
      };
    }
  }

  public static final class InsercionObservada implements StatementInspector {
    @Override
    public String inspect(String sql) {
      Runnable observar = OBSERVAR_INSERT.get();
      if (observar != null && sql.contains("insert into usuarios")) {
        OBSERVAR_INSERT.remove();
        observar.run();
      }
      return sql;
    }
  }

  @Test
  void jsonMalFormadoTieneRespuestaUniformeSinRepetirElCuerpo() throws Exception {
    String marcador = "M7_JSON_SINTETICO";
    var respuesta = enviar("POST", REGISTRO, null, "{\"contrasena\":\"" + marcador + "\",");
    assertThat(respuesta.statusCode()).isEqualTo(400);
    assertThat(respuesta.body()).doesNotContain(marcador, "JsonParseException", "HttpMessageNotReadableException");
    comprobarComun(respuesta, 400, "JSON_INVALIDO");
  }

  @Test
  void validacionAnidadaConservaLasRutasIndexadas() throws Exception {
    var cuenta = cuenta();
    var antes = finanzas(cuenta.id());
    var respuesta = post(MOVIMIENTOS, cuenta.token(), Map.of(
        "concepto", "M7", "tipo", "GASTO", "fecha", "2026-11-20", "importe", 10,
        "coberturas", List.of(Map.of("importe", 0))));
    assertThat(respuesta.statusCode()).isEqualTo(400);
    var errores = cuerpo(respuesta).path("errores");
    assertThat(errores.path("coberturas[0].sobreOrigenId").asString("")).isNotBlank();
    assertThat(errores.path("coberturas[0].importe").asString("")).isNotBlank();
    assertThat(finanzas(cuenta.id())).isEqualTo(antes);
    comprobarComun(respuesta, 400, "VALIDACION");
  }

  @Test
  void validacionDeContrasenaConservaElCampoSinExponerSuValor() throws Exception {
    String email = correo();
    String larga = "M7_CLAVE_SINTETICA_" + "á".repeat(40);
    var respuesta = post(REGISTRO, null, Map.of("nombre", "Prueba M7", "email", email, "contrasena", larga));
    assertThat(respuesta.statusCode()).isEqualTo(400);
    assertThat(cuerpo(respuesta).path("errores").path("contrasena").asString("")).contains("72 bytes");
    assertThat(respuesta.body()).doesNotContain(larga, "M7_CLAVE_SINTETICA_", "rejectedValue", "\"token\"");
    assertThat(cuentas(email)).isZero();
    comprobarComun(respuesta, 400, "VALIDACION");
  }

  @Test
  void coberturaInsuficienteConservaDetallesSinEscriturasParciales() throws Exception {
    var cuenta = cuenta();
    long destino = sobre(cuenta, "Destino M7");
    long donante = sobre(cuenta, "Donante M7");
    jdbc.sql("""
        INSERT INTO movimientos(usuario_id, sobre_id, tipo, importe, concepto, fecha)
        VALUES (:usuario, :sobre, 'INGRESO', 30, 'M7 sintético', date '2026-11-20')
        """).param("usuario", cuenta.id()).param("sobre", donante).update();
    var antes = finanzas(cuenta.id());

    var respuesta = post(MOVIMIENTOS, cuenta.token(), Map.of(
        "concepto", "M7", "tipo", "GASTO", "fecha", "2026-11-20", "importe", 20, "sobreId", destino));
    assertThat(respuesta.statusCode()).isEqualTo(409);
    var detalle = cuerpo(respuesta);
    assertThat(detalle.path("tipo").asString("")).isEqualTo("COBERTURA_INSUFICIENTE");
    assertThat(detalle.path("mensaje").asString("")).isEqualTo("No hay saldo suficiente para realizar este gasto.");
    assertThat(detalle.path("importeGasto").decimalValue()).isEqualByComparingTo("20");
    assertThat(detalle.path("saldoSobre").decimalValue()).isZero();
    assertThat(detalle.path("saldoSinAsignar").decimalValue()).isZero();
    assertThat(detalle.path("importePendiente").decimalValue()).isEqualByComparingTo("20");
    assertThat(detalle.path("sobresDisponibles").size()).isOne();
    var disponible = detalle.path("sobresDisponibles").path(0);
    assertThat(disponible.path("sobreId").longValue()).isEqualTo(donante);
    assertThat(disponible.path("nombre").asString("")).isEqualTo("Donante M7");
    assertThat(disponible.path("saldoDisponible").decimalValue()).isEqualByComparingTo("30");
    assertThat(finanzas(cuenta.id())).isEqualTo(antes);
    comprobarComun(respuesta, 409, "COBERTURA_INSUFICIENTE");
  }

  @Test
  void recursoAjenoEInexistenteDevuelvenElMismoErrorSeguro() throws Exception {
    var titular = cuenta();
    var otra = cuenta();
    long ajeno = sobre(otra, "M7_NOMBRE_AJENO_SINTETICO");
    var respuesta = enviar("GET", "/api/sobres/" + ajeno, titular.token(), null);
    var inexistente = enviar("GET", "/api/sobres/" + Long.MAX_VALUE, titular.token(), null);
    assertThat(respuesta.statusCode()).isEqualTo(404);
    assertThat(inexistente.statusCode()).isEqualTo(404);
    assertThat(cuerpo(respuesta)).isEqualTo(cuerpo(inexistente));
    assertThat(respuesta.body()).doesNotContain("M7_NOMBRE_AJENO_SINTETICO");
    assertThat(cuerpo(respuesta).path("message").asString("")).isEqualTo("Sobre no encontrado");
    comprobarComun(respuesta, 404, "RECURSO_NO_ENCONTRADO");
  }

  @Test
  void emailDuplicadoSecuencialDevuelveCodigoEspecifico() throws Exception {
    String email = correo();
    assertThat(registrar(email, "Primera cuenta").statusCode()).isEqualTo(201);
    var respuesta = registrar(email, "Segunda cuenta");
    assertThat(cuentas(email)).isOne();
    assertThat(cuerpo(respuesta).path("error").asString("")).isEqualTo("Ya existe un usuario con ese email");
    sinDetalleSql(respuesta, email);
    comprobarComun(respuesta, 409, "EMAIL_DUPLICADO");
  }

  @Test
  void dosRegistrosRealesConElMismoEmailDevuelvenUn201YUn409() throws Exception {
    String email = correo();
    var ambasLecturas = new CyclicBarrier(2);
    Set<Integer> conexiones = ConcurrentHashMap.newKeySet();
    var resultadosTx = new ConcurrentLinkedQueue<Integer>();
    var transaccionesAntesDeConsultar = new AtomicInteger();
    var lectura = new TransactionTemplate(transactions);
    lectura.setReadOnly(true);
    OBSERVAR_EMAIL.put(email, invocacion -> {
      // Se mantiene prestada la conexión de cada SELECT hasta completar ambas lecturas.
      // La transacción de prueba termina antes de que el servicio llegue a save.
      if (TransactionSynchronizationManager.isActualTransactionActive()) transaccionesAntesDeConsultar.incrementAndGet();
      Boolean existe = lectura.execute(estado -> {
        conexiones.add(jdbc.sql("SELECT pg_backend_pid()").query(Integer.class).single());
        try {
          boolean encontrado = (boolean) invocacion.proceed();
          assertThat(encontrado).isFalse();
          ambasLecturas.await(15, TimeUnit.SECONDS);
          return encontrado;
        } catch (Throwable fallo) {
          throw new AssertionError("No se completaron ambas comprobaciones reales de email", fallo);
        }
      });
      OBSERVAR_INSERT.set(() -> {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
          @Override
          public void afterCompletion(int estado) {
            resultadosTx.add(estado);
          }
        });
      });
      return existe;
    });

    List<HttpResponse<String>> respuestas;
    try (var hilos = Executors.newFixedThreadPool(2)) {
      var primera = hilos.submit(() -> registrar(email, "Registro concurrente A"));
      var segunda = hilos.submit(() -> registrar(email, "Registro concurrente B"));
      respuestas = List.of(primera.get(30, TimeUnit.SECONDS), segunda.get(30, TimeUnit.SECONDS));
    } finally {
      OBSERVAR_EMAIL.remove(email);
    }
    assertThat(conexiones).hasSize(2);
    assertThat(cuentas(email)).isOne();
    assertThat(resultadosTx).containsExactlyInAnyOrder(
        TransactionSynchronization.STATUS_COMMITTED, TransactionSynchronization.STATUS_ROLLED_BACK);
    var codigos = respuestas.stream().map(HttpResponse::statusCode).toList();
    System.out.println("M7 registro concurrente HTTP " + codigos + ", dos conexiones, una fila");
    System.out.println("M7 transacciones antes de consultar email=" + transaccionesAntesDeConsultar.get()
        + ", términos INSERT=" + resultadosTx);
    for (var respuesta : respuestas) {
      if (respuesta.statusCode() != 201) sinDetalleSql(respuesta, email);
    }
    assertThat(codigos).containsExactlyInAnyOrder(201, 409);
    comprobarComun(respuestas.stream().filter(r -> r.statusCode() == 409).findFirst().orElseThrow(),
        409, "EMAIL_DUPLICADO");
  }

  @Test
  void falloRealDeOtraRestriccionDevuelveUn500Seguro() throws Exception {
    String email = correo();
    String marcador = "M7_VALOR_DE_FILA_SINTETICO";
    jdbc.sql("""
        ALTER TABLE usuarios ADD CONSTRAINT m7_nombre_sintetico CHECK (nombre <> 'M7_VALOR_DE_FILA_SINTETICO')
        """).update();
    try {
      var respuesta = registrar(email, marcador);
      assertThat(cuentas(email)).isZero();
      sinDetalleSql(respuesta, marcador);
      assertThat(respuesta.body()).doesNotContain(email, "m7_nombre_sintetico", "23514");
      comprobarComun(respuesta, 500, "ERROR_INTERNO");
    } finally {
      jdbc.sql("ALTER TABLE usuarios DROP CONSTRAINT m7_nombre_sintetico").update();
    }
  }

  @Test
  void bearerSinCredencialesMantieneSuCabeceraYLoginIncorrectoSuMensaje() throws Exception {
    var sinBearer = enviar("GET", "/api/usuarios/me", null, null);
    assertThat(sinBearer.statusCode()).isEqualTo(401);
    assertThat(sinBearer.headers().firstValue("WWW-Authenticate")).hasValueSatisfying(v -> assertThat(v).startsWith("Bearer"));
    assertThat(sinBearer.body()).isEmpty();
    var login = post(LOGIN, null, Map.of("email", correo(), "contrasena", CLAVE));
    assertThat(login.statusCode()).isEqualTo(401);
    assertThat(cuerpo(login).path("message").asString("")).isEqualTo("Credenciales incorrectas");
    assertThat(cuerpo(login).has("token")).isFalse();
  }

  private Cuenta cuenta() throws Exception {
    String email = correo();
    var alta = registrar(email, "Titular M7");
    assertThat(alta.statusCode()).isEqualTo(201);
    var login = post(LOGIN, null, Map.of("email", email, "contrasena", CLAVE));
    assertThat(login.statusCode()).isEqualTo(200);
    return new Cuenta(cuerpo(alta).path("id").longValue(), cuerpo(login).path("token").asString(""));
  }

  private long sobre(Cuenta cuenta, String nombre) throws Exception {
    var respuesta = post("/api/sobres", cuenta.token(), Map.of("nombre", nombre));
    assertThat(respuesta.statusCode()).isEqualTo(201);
    return cuerpo(respuesta).path("id").longValue();
  }

  private static String correo() {
    return "m7-" + UUID.randomUUID() + "@example.test";
  }

  private long cuentas(String email) {
    return jdbc.sql("SELECT count(*) FROM usuarios WHERE email = :email").param("email", email).query(Long.class).single();
  }

  private List<List<Map<String, Object>>> finanzas(long id) {
    return List.of("movimientos", "movimientos_presupuesto", "sobres").stream()
        .map(tabla -> jdbc.sql("SELECT * FROM " + tabla + " WHERE usuario_id = :id ORDER BY id")
            .param("id", id).query().listOfRows()).toList();
  }

  private HttpResponse<String> registrar(String email, String nombre) throws Exception {
    return post(REGISTRO, null, Map.of("nombre", nombre, "email", email, "contrasena", CLAVE));
  }

  private HttpResponse<String> post(String ruta, String bearer, Map<String, ?> datos) throws Exception {
    return enviar("POST", ruta, bearer, json.writeValueAsString(datos));
  }

  private HttpResponse<String> enviar(String metodo, String ruta, String bearer, String contenido) throws Exception {
    var peticion = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + puerto + ruta))
        .timeout(Duration.ofSeconds(25)).header("Accept", "application/json");
    if (bearer != null) peticion.header("Authorization", "Bearer " + bearer);
    if (contenido != null) peticion.header("Content-Type", "application/json");
    return HTTP.send(peticion.method(metodo, contenido == null ? HttpRequest.BodyPublishers.noBody()
        : HttpRequest.BodyPublishers.ofString(contenido)).build(), HttpResponse.BodyHandlers.ofString());
  }

  private JsonNode cuerpo(HttpResponse<String> respuesta) {
    return json.readTree(respuesta.body());
  }

  private void comprobarComun(HttpResponse<String> respuesta, int status, String codigo) {
    assertThat(respuesta.statusCode()).isEqualTo(status);
    var cuerpo = cuerpo(respuesta);
    assertThat(cuerpo.path("codigo").asString("")).isEqualTo(codigo);
    assertThat(cuerpo.path("status").asInt()).isEqualTo(status);
    assertThat(cuerpo.path("mensaje").asString("")).isNotBlank();
  }

  private static void sinDetalleSql(HttpResponse<String> respuesta, String marcador) {
    assertThat(respuesta.body()).doesNotContain(marcador, "usuarios_email_key", "23505",
        "PSQLException", "DataIntegrityViolationException", "insert into", "\"trace\"");
  }

  private record Cuenta(long id, String token) {}
}
