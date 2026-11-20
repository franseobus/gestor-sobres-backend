package com.example.demo.validacion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.example.demo.ingreso.IngresoService;
import com.example.demo.ingreso.dto.IngresoRequest;
import com.example.demo.movimiento.MovimientoService;
import com.example.demo.movimiento.TipoMovimiento;
import com.example.demo.movimiento.dto.CoberturaMovimientoRequest;
import com.example.demo.movimiento.dto.MovimientoRequest;
import com.example.demo.presupuesto.MovimientoPresupuestoService;
import com.example.demo.presupuesto.MovimientoPresupuestoService.SaldosPresupuesto;
import com.example.demo.seguridad.JwtService;
import com.example.demo.sobre.SobreService;
import com.example.demo.sobre.dto.CrearSobreRequest;
import com.example.demo.support.IsolatedPostgres;
import com.example.demo.usuario.UsuarioService;
import com.example.demo.usuario.dto.RegistroUsuarioRequest;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "server.address=127.0.0.1")
@IsolatedPostgres
class ValidacionSolicitudesTests {

  private static final String MOVIMIENTOS = "/api/movimientos";
  private static final String INGRESOS = "/api/ingresos-recurrentes";
  private static final String USUARIOS = "/api/usuarios";
  private static final LocalDate FECHA = LocalDate.of(2026, 11, 20);
  private static final BigDecimal CIEN = new BigDecimal("100");
  private static final BigDecimal CUARENTA = new BigDecimal("40");
  private static final BigDecimal VEINTE = new BigDecimal("20");

  private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
  @LocalServerPort private int puerto;
  @Autowired private JdbcClient jdbc;
  @Autowired private ObjectMapper json;
  @Autowired private UsuarioService usuarios;
  @Autowired private JwtService jwt;
  @Autowired private SobreService sobres;
  @Autowired private MovimientoService movimientos;
  @Autowired private IngresoService ingresos;
  @Autowired private MovimientoPresupuestoService presupuesto;

  @ParameterizedTest(name = "{0} con {1}")
  @MethodSource("operacionesConListasInvalidas")
  void rechazaElementosInvalidosConUnErrorDeCampoYConservaLasFilas(Operacion operacion, ListaInvalida forma)
      throws Exception {
    Solicitud solicitud = preparar(operacion);
    Estado antes = estado(solicitud.titular().id());
    Object lista = switch (forma) {
      case SOLO_NULO -> Collections.singletonList(null);
      case VALIDO_Y_NULO -> Arrays.asList(solicitud.elementoValido(), null);
      case CAMPOS_INVALIDOS -> List.of(Map.of("importe", 0));
    };
    solicitud.cuerpo().put(solicitud.campoLista(), lista);

    Respuesta respuesta = enviar(solicitud);

    assertAll(
        () -> assertThat(estado(solicitud.titular().id())).as("estado persistido tras la petición").isEqualTo(antes),
        () -> assertThat(respuesta.codigo()).as("HTTP de validación").isEqualTo(400),
        () -> {
          String campo = solicitud.campoLista();
          if (forma == ListaInvalida.CAMPOS_INVALIDOS) {
            comprobarCampo(respuesta, campo + "[0].importe");
            comprobarCampo(respuesta, campo + "[0]." + solicitud.campoId());
          } else {
            int indice = forma == ListaInvalida.SOLO_NULO ? 0 : 1;
            comprobarCampo(respuesta, campo + "[" + indice + "]");
          }
        });
  }

  static Stream<Arguments> operacionesConListasInvalidas() {
    return Arrays.stream(Operacion.values()).flatMap(operacion ->
        Arrays.stream(ListaInvalida.values()).map(forma -> Arguments.of(operacion, forma)));
  }

  @ParameterizedTest
  @EnumSource(Operacion.class)
  void laListaValidaPermiteEjecutarLaMismaOperacion(Operacion operacion) throws Exception {
    Solicitud solicitud = preparar(operacion);
    solicitud.cuerpo().put(solicitud.campoLista(), List.of(solicitud.elementoValido()));

    Respuesta respuesta = enviar(solicitud);

    assertThat(respuesta.codigo()).isEqualTo(operacion == Operacion.CREAR_MOVIMIENTO ? 201 : 200);
    if (solicitud.campoLista().equals("coberturas")) {
      assertThat(respuesta.cuerpo().path("importe").decimalValue()).isEqualByComparingTo(CUARENTA);
      assertThat(presupuesto.consultarSaldos(solicitud.titular().id()).saldosSobres().values())
          .extracting(BigDecimal::stripTrailingZeros)
          .containsExactlyInAnyOrder(new BigDecimal("60").stripTrailingZeros(), BigDecimal.ZERO);
    } else {
      boolean activo = operacion == Operacion.ACTUALIZAR_INGRESO;
      assertThat(respuesta.cuerpo().path("activo").booleanValue()).isEqualTo(activo);
      assertThat(jdbc.sql("SELECT presupuesto_mensual FROM sobres WHERE usuario_id = :usuario")
          .param("usuario", solicitud.titular().id()).query(BigDecimal.class).single())
          .isEqualByComparingTo(activo ? "60" : "0");
    }
  }

  @ParameterizedTest
  @EnumSource(ListaOpcional.class)
  void editarMetadatosConservaLaDistincionDeCoberturasDeA8(ListaOpcional forma) throws Exception {
    Solicitud solicitud = preparar(Operacion.EDITAR_MOVIMIENTO);
    solicitud.cuerpo().put("importe", VEINTE);
    aplicarListaOpcional(solicitud, forma);
    Estado antes = estado(solicitud.titular().id());

    Respuesta respuesta = enviar(solicitud);

    Estado despues = estado(solicitud.titular().id());
    if (forma == ListaOpcional.VACIA) {
      assertThat(respuesta.codigo()).isEqualTo(409);
      assertThat(respuesta.cuerpo().path("tipo").asString("")).isEqualTo("COBERTURA_INSUFICIENTE");
      assertThat(despues).isEqualTo(antes);
    } else {
      assertThat(respuesta.codigo()).isEqualTo(200);
      assertThat(respuesta.cuerpo().path("concepto").asString("")).isEqualTo(solicitud.cuerpo().get("concepto"));
      assertThat(despues.finanzas().get("movimientos_presupuesto"))
          .isEqualTo(antes.finanzas().get("movimientos_presupuesto"));
      assertThat(despues.saldos()).isEqualTo(antes.saldos());
    }
  }

  @ParameterizedTest(name = "{0} con lista {1}")
  @MethodSource("operacionesConReduccionesOpcionales")
  void conservaLaSemanticaDeLaListaDeReducciones(Operacion operacion, ListaOpcional forma) throws Exception {
    Solicitud solicitud = preparar(operacion);
    aplicarListaOpcional(solicitud, forma);
    Estado antes = estado(solicitud.titular().id());

    Respuesta respuesta = enviar(solicitud);

    assertAll(
        () -> assertThat(estado(solicitud.titular().id())).isEqualTo(antes),
        () -> assertThat(respuesta.codigo()).isEqualTo(400),
        () -> {
          if (forma == ListaOpcional.VACIA) {
            assertThat(respuesta.cuerpo().path("message").asString("")).contains("deben sumar exactamente");
          } else {
            comprobarCampo(respuesta, solicitud.campoLista());
          }
        });
  }

  static Stream<Arguments> operacionesConReduccionesOpcionales() {
    return Stream.of(Operacion.ACTUALIZAR_INGRESO, Operacion.DESACTIVAR_INGRESO).flatMap(operacion ->
        Arrays.stream(ListaOpcional.values()).map(forma -> Arguments.of(operacion, forma)));
  }

  @ParameterizedTest
  @EnumSource(value = Operacion.class, names = {"ACTUALIZAR_INGRESO", "DESACTIVAR_INGRESO"})
  void lasReduccionesVaciasSeAceptanCuandoNoHayQueAjustarPresupuestos(Operacion operacion) throws Exception {
    boolean desactivar = operacion == Operacion.DESACTIVAR_INGRESO;
    Solicitud solicitud = prepararIngreso(crearTitular(), desactivar, BigDecimal.ZERO);
    aplicarListaOpcional(solicitud, ListaOpcional.VACIA);

    Respuesta respuesta = enviar(solicitud);

    assertThat(respuesta.codigo()).isEqualTo(200);
    assertThat(respuesta.cuerpo().path("activo").booleanValue()).isEqualTo(!desactivar);
    assertThat(presupuesto.consultarSaldos(solicitud.titular().id()).sinAsignar()).isEqualByComparingTo(CIEN);
  }

  @ParameterizedTest
  @EnumSource(ClavePrueba.class)
  void elRegistroAplicaElLimiteDeBytesUtf8YPermiteAutenticarseEnElLimite(ClavePrueba caso) throws Exception {
    String clave = caso.unidad.repeat(caso.repeticiones) + caso.sufijo;
    assertThat(clave.getBytes(StandardCharsets.UTF_8).length).isEqualTo(caso.bytes);
    assertThat(clave.length()).isEqualTo(caso.unidadesUtf16);
    String email = emailNuevo();
    Map<String, Object> antes = recuentos();

    Respuesta registro = enviar("POST", USUARIOS + "/registro", null,
        Map.of("nombre", "Titular sintético M2", "email", email, "contrasena", clave));

    if (caso.bytes > 72) {
      boolean rechazoBCrypt = "password cannot be more than 72 bytes"
          .equals(registro.cuerpo().path("error").asString(""));
      assertAll(
          () -> assertThat(recuentos()).as("sin usuarios ni registros financieros nuevos").isEqualTo(antes),
          () -> assertThat(buscarUsuario(email)).isEmpty(),
          () -> assertThat(registro.codigo())
              .as("HTTP para más de 72 bytes UTF-8 (rechazo directo de BCrypt: %s)", rechazoBCrypt).isEqualTo(400),
          () -> comprobarCampo(registro, "contrasena"));
    } else {
      assertThat(registro.codigo()).isEqualTo(201);
      Long id = registro.cuerpo().path("id").longValue();
      assertThat(buscarUsuario(email)).containsExactly(id);
      Respuesta login = enviar("POST", USUARIOS + "/login", null, Map.of("email", email, "contrasena", clave));
      assertThat(login.codigo()).isEqualTo(200);
      assertThat(login.cuerpo().path("token").isTextual()).isTrue();
      Respuesta perfil = enviar("GET", USUARIOS + "/me", login.cuerpo().path("token").stringValue(), null);
      assertThat(perfil.codigo()).isEqualTo(200);
      assertThat(perfil.cuerpo().path("id").longValue()).isEqualTo(id);
    }
  }

  @ParameterizedTest
  @EnumSource(value = ClavePrueba.class, names = {"ASCII_72", "MULTIBYTE_72", "SUPLEMENTARIA_72"})
  void elLoginRechazaUnSufijoSobreUnaContrasenaValidaDe72Bytes(ClavePrueba caso) throws Exception {
    String clave = caso.unidad.repeat(caso.repeticiones);
    String email = emailNuevo();
    assertThat(clave.getBytes(StandardCharsets.UTF_8).length).isEqualTo(72);
    assertThat(enviar("POST", USUARIOS + "/registro", null,
        Map.of("nombre", "Titular sintético M2", "email", email, "contrasena", clave)).codigo()).isEqualTo(201);
    Respuesta exacta = autenticar(email, clave);
    assertThat(exacta.codigo()).isEqualTo(200);
    assertThat(exacta.cuerpo().path("token").isTextual()).isTrue();
    String ampliada = clave + "x";
    assertThat(ampliada.getBytes(StandardCharsets.UTF_8).length).isEqualTo(73);
    if (caso != ClavePrueba.ASCII_72) {
      assertThat(ampliada.length()).isLessThan(72);
    }

    comprobarLoginRechazado(email, ampliada, 400);
  }

  @ParameterizedTest
  @EnumSource(ControlLogin.class)
  void elLoginMantieneElRechazoDeCredencialesIncorrectas(ControlLogin caso) throws Exception {
    String email = emailNuevo();
    if (caso == ControlLogin.CONTRASENA_INCORRECTA) {
      assertThat(enviar("POST", USUARIOS + "/registro", null,
          Map.of("nombre", "Titular sintético M2", "email", email, "contrasena", "v".repeat(12)))
          .codigo()).isEqualTo(201);
    }
    boolean exceso = caso == ControlLogin.USUARIO_INEXISTENTE_CON_EXCESO;
    comprobarLoginRechazado(email, "w".repeat(exceso ? 73 : 7), exceso ? 400 : 401);
  }

  private Respuesta autenticar(String email, String clave) throws Exception {
    return enviar("POST", USUARIOS + "/login", null, Map.of("email", email, "contrasena", clave));
  }

  private void comprobarLoginRechazado(String email, String clave, int codigo) throws Exception {
    var antes = recuentos();
    List<Long> usuariosAntes = buscarUsuario(email);
    var huellaAntes = huellaUsuario(email);
    List<Estado> finanzasAntes = usuariosAntes.stream().map(this::estado).toList();

    Respuesta respuesta = autenticar(email, clave);

    assertAll(
        () -> assertThat(respuesta.codigo()).as("HTTP de login").isEqualTo(codigo),
        () -> assertThat(respuesta.cuerpo().has("token")).as("se emitió un JWT").isFalse(),
        () -> {
          if (codigo == 400) {
            comprobarCampo(respuesta, "contrasena");
          } else {
            assertThat(respuesta.cuerpo().path("message").asString("")).isEqualTo("Credenciales incorrectas");
          }
        },
        () -> assertThat(recuentos()).isEqualTo(antes),
        () -> assertThat(buscarUsuario(email)).isEqualTo(usuariosAntes),
        () -> assertThat(huellaUsuario(email).equals(huellaAntes)).as("fila de usuario intacta").isTrue(),
        () -> assertThat(usuariosAntes.stream().map(this::estado).toList()).isEqualTo(finanzasAntes));
  }

  private List<String> huellaUsuario(String email) {
    return jdbc.sql("SELECT md5(CAST(u AS text)) FROM usuarios u WHERE email = :email")
        .param("email", email).query(String.class).list();
  }

  private Solicitud preparar(Operacion operacion) {
    Titular titular = crearTitular();
    return switch (operacion) {
      case CREAR_MOVIMIENTO -> prepararMovimiento(titular, false);
      case EDITAR_MOVIMIENTO -> prepararMovimiento(titular, true);
      case ACTUALIZAR_INGRESO -> prepararIngreso(titular, false, CIEN);
      case DESACTIVAR_INGRESO -> prepararIngreso(titular, true, CIEN);
    };
  }

  private Titular crearTitular() {
    String email = emailNuevo();
    Long id = usuarios.registrarUsuario(new RegistroUsuarioRequest("Titular M2", email, "fixture-sintetico")).id();
    return new Titular(id, jwt.generarToken(id, email));
  }

  private Solicitud prepararMovimiento(Titular titular, boolean editar) {
    Long origen = crearSobre(titular, "Origen M2", BigDecimal.ZERO);
    Long destino = crearSobre(titular, "Destino M2", BigDecimal.ZERO);
    movimientos.crearMovimiento(titular.id(), new MovimientoRequest(
        "Fondos M2", CIEN, TipoMovimiento.INGRESO, FECHA, origen, null));
    String ruta = MOVIMIENTOS;
    if (editar) {
      Long movimiento = movimientos.crearMovimiento(titular.id(), new MovimientoRequest(
          "Gasto original M2", VEINTE, TipoMovimiento.GASTO, FECHA, destino,
          List.of(new CoberturaMovimientoRequest(origen, VEINTE)))).id();
      ruta += "/" + movimiento;
    }
    SaldosPresupuesto saldos = presupuesto.consultarSaldos(titular.id());
    assertThat(saldos.saldosSobres().get(destino)).isZero();
    assertThat(saldos.sinAsignar()).isZero();
    assertThat(saldos.saldosSobres().get(origen)).isEqualByComparingTo(editar ? "80" : "100");
    return new Solicitud(titular, editar ? "PUT" : "POST", ruta,
        new LinkedHashMap<>(Map.of("concepto", "Gasto solicitado M2", "importe", CUARENTA, "tipo", "GASTO",
            "fecha", FECHA, "sobreId", destino)),
        "coberturas", "sobreOrigenId", Map.of("sobreOrigenId", origen, "importe", CUARENTA));
  }

  private Solicitud prepararIngreso(Titular titular, boolean desactivar, BigDecimal presupuestoMensual) {
    Long ingreso = ingresos.crearIngreso(titular.id(), new IngresoRequest("Ingreso M2", CIEN)).id();
    Long sobre = crearSobre(titular, "Presupuesto M2", presupuestoMensual);
    assertThat(presupuesto.consultarSaldos(titular.id()).saldosSobres().get(sobre))
        .isEqualByComparingTo(presupuestoMensual);
    var cuerpo = new LinkedHashMap<String, Object>();
    if (!desactivar) {
      cuerpo.put("nombre", "Ingreso actualizado M2");
      cuerpo.put("importe", new BigDecimal("60"));
    }
    return new Solicitud(titular, desactivar ? "PATCH" : "PUT",
        INGRESOS + "/" + ingreso + (desactivar ? "/desactivar" : ""), cuerpo,
        "reduccionesPresupuesto", "sobreId", Map.of("sobreId", sobre, "importe", desactivar ? CIEN : CUARENTA));
  }

  private Long crearSobre(Titular titular, String nombre, BigDecimal mensual) {
    return sobres.crearSobre(titular.id(),
        new CrearSobreRequest(nombre, null, null, null, BigDecimal.ZERO, mensual, 1)).id();
  }

  private static void aplicarListaOpcional(Solicitud solicitud, ListaOpcional forma) {
    switch (forma) {
      case OMITIDA -> solicitud.cuerpo().remove(solicitud.campoLista());
      case NULA -> solicitud.cuerpo().put(solicitud.campoLista(), null);
      case VACIA -> solicitud.cuerpo().put(solicitud.campoLista(), List.of());
    }
  }

  private static void comprobarCampo(Respuesta respuesta, String campo) {
    JsonNode error = respuesta.cuerpo().path("errores").path(campo);
    assertThat(error.isTextual() && !error.stringValue().isBlank())
        .as("mensaje de validación de '%s' (HTTP %s)", campo, respuesta.codigo()).isTrue();
  }

  private Respuesta enviar(Solicitud solicitud) throws Exception {
    return enviar(solicitud.metodo(), solicitud.ruta(), solicitud.titular().token(), solicitud.cuerpo());
  }

  private Respuesta enviar(String metodo, String ruta, String token, Object cuerpo) throws Exception {
    var peticion = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + puerto + ruta))
        .timeout(Duration.ofSeconds(15)).header("Accept", "application/json");
    if (token != null) {
      peticion.header("Authorization", "Bearer " + token);
    }
    if (cuerpo == null) {
      peticion.method(metodo, HttpRequest.BodyPublishers.noBody());
    } else {
      peticion.header("Content-Type", "application/json").method(metodo,
          HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(cuerpo)));
    }
    var respuesta = HTTP.send(peticion.build(), HttpResponse.BodyHandlers.ofByteArray());
    return new Respuesta(respuesta.statusCode(), json.readTree(respuesta.body()));
  }

  private Estado estado(Long usuario) {
    var filas = new LinkedHashMap<String, List<Map<String, Object>>>();
    for (String tabla : List.of("sobres", "movimientos", "movimientos_presupuesto",
        "ingresos_recurrentes", "gastos_recurrentes", "notificaciones")) {
      filas.put(tabla, jdbc.sql("SELECT * FROM " + tabla + " WHERE usuario_id = :usuario ORDER BY id")
          .param("usuario", usuario).query().listOfRows());
    }
    for (String configuracion : List.of("ingresos_recurrentes", "gastos_recurrentes")) {
      String ejecuciones = configuracion + "_ejecuciones";
      String intentos = ejecuciones + "_intentos";
      String fk = configuracion.startsWith("ingresos") ? "ingreso_recurrente_id" : "gasto_recurrente_id";
      String relacion = " FROM " + ejecuciones + " e JOIN " + configuracion + " r ON r.id = e." + fk;
      filas.put(ejecuciones, jdbc.sql("SELECT e.*" + relacion + " WHERE r.usuario_id = :usuario ORDER BY e.id")
          .param("usuario", usuario).query().listOfRows());
      filas.put(intentos, jdbc.sql("SELECT i.*" + relacion + " JOIN " + intentos + " i ON i.ejecucion_id = e.id"
          + " WHERE r.usuario_id = :usuario ORDER BY i.id").param("usuario", usuario).query().listOfRows());
    }
    return new Estado(filas, presupuesto.consultarSaldos(usuario));
  }

  private Map<String, Object> recuentos() {
    return jdbc.sql("""
        SELECT (SELECT count(*) FROM usuarios) AS usuarios,
               (SELECT count(*) FROM sobres) AS sobres,
               (SELECT count(*) FROM movimientos) AS movimientos,
               (SELECT count(*) FROM movimientos_presupuesto) AS presupuesto,
               (SELECT count(*) FROM ingresos_recurrentes) AS ingresos,
               (SELECT count(*) FROM gastos_recurrentes) AS gastos,
               (SELECT count(*) FROM ingresos_recurrentes_ejecuciones) AS obligaciones_ingreso,
               (SELECT count(*) FROM gastos_recurrentes_ejecuciones) AS obligaciones_gasto,
               (SELECT count(*) FROM ingresos_recurrentes_ejecuciones_intentos) AS intentos_ingreso,
               (SELECT count(*) FROM gastos_recurrentes_ejecuciones_intentos) AS intentos_gasto,
               (SELECT count(*) FROM notificaciones) AS notificaciones
        """).query().singleRow();
  }

  private List<Long> buscarUsuario(String email) {
    return jdbc.sql("SELECT id FROM usuarios WHERE email = :email")
        .param("email", email).query(Long.class).list();
  }

  private static String emailNuevo() {
    return "m2-" + UUID.randomUUID() + "@example.test";
  }

  private enum Operacion { CREAR_MOVIMIENTO, EDITAR_MOVIMIENTO, ACTUALIZAR_INGRESO, DESACTIVAR_INGRESO }
  private enum ListaInvalida { SOLO_NULO, VALIDO_Y_NULO, CAMPOS_INVALIDOS }
  private enum ListaOpcional { OMITIDA, NULA, VACIA }
  private enum ControlLogin { CONTRASENA_INCORRECTA, USUARIO_INEXISTENTE, USUARIO_INEXISTENTE_CON_EXCESO }

  private enum ClavePrueba {
    ASCII_72("x", 72, "", 72, 72),
    ASCII_73("x", 73, "", 73, 73),
    MULTIBYTE_72("é", 36, "", 72, 36),
    MULTIBYTE_73("é", 36, "x", 73, 37),
    SUPLEMENTARIA_72("🔷", 18, "", 72, 36),
    SUPLEMENTARIA_76("🔷", 19, "", 76, 38);

    final String unidad;
    final int repeticiones;
    final String sufijo;
    final int bytes;
    final int unidadesUtf16;

    ClavePrueba(String unidad, int repeticiones, String sufijo, int bytes, int unidadesUtf16) {
      this.unidad = unidad;
      this.repeticiones = repeticiones;
      this.sufijo = sufijo;
      this.bytes = bytes;
      this.unidadesUtf16 = unidadesUtf16;
    }
  }

  private record Titular(Long id, String token) {}
  private record Solicitud(Titular titular, String metodo, String ruta, Map<String, Object> cuerpo,
      String campoLista, String campoId, Map<String, Object> elementoValido) {}
  private record Respuesta(int codigo, JsonNode cuerpo) {}
  private record Estado(Map<String, List<Map<String, Object>>> finanzas, SaldosPresupuesto saldos) {}
}
