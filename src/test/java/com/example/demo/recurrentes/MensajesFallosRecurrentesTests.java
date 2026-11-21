package com.example.demo.recurrentes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestReporter;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

import com.example.demo.gasto.GastoRecurrenteEjecucionIntento;
import com.example.demo.gasto.GastoRecurrenteEjecucionIntentoRepository;
import com.example.demo.gasto.GastoRecurrenteEjecucionIntentoService;
import com.example.demo.gasto.GastoRecurrenteEjecucionService;
import com.example.demo.gasto.ResultadoGastoRecurrenteIntento;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionIntento;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionIntentoRepository;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionService;
import com.example.demo.ingreso.ResultadoIngresoRecurrenteIntento;
import com.example.demo.notificacion.Notificacion;
import com.example.demo.notificacion.NotificacionRepository;
import com.example.demo.presupuesto.MovimientoPresupuestoService;
import com.example.demo.presupuesto.MovimientoPresupuestoService.SaldosPresupuesto;
import com.example.demo.seguridad.JwtService;
import com.example.demo.support.IsolatedPostgres;
import com.example.demo.usuario.UsuarioService;
import com.example.demo.usuario.dto.RegistroUsuarioRequest;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.JsonNode;

@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@IsolatedPostgres
class MensajesFallosRecurrentesTests {

  private static final LocalDate VENCIMIENTO = LocalDate.of(2026, 2, 1);
  private static final String SIN_FONDOS = "No hay saldo suficiente para realizar este gasto.";
  private static final String DETALLE_INTERNO = "M4_DIAGNOSTICO_SINTETICO_EJECUCION";
  private static final String DETALLE_REGISTRO = "M4_DIAGNOSTICO_SINTETICO_REGISTRO";
  private static final String DETALLE_LEGADO = "M4_DIAGNOSTICO_SINTETICO_LEGADO";
  private static final String DETALLE_CAUSA = "M4_DIAGNOSTICO_SINTETICO_CAUSA";
  private static final String DETALLE_SQL = "M4_DIAGNOSTICO_SINTETICO_POSTGRES";
  private static final String ERROR_GASTO = "No se pudo ejecutar el gasto recurrente.";
  private static final String ERROR_INGRESO = "No se pudo ejecutar el ingreso recurrente.";
  private static final String TITULO_LEGADO = "M4_TITULO_TECNICO_SINTETICO";
  private static final String NOMBRE_AJENO = "M4_NOMBRE_SINTETICO_DEL_OTRO_TITULAR";
  static final String REVISION = "OBLIGACION_RECURRENTE_REVISION";

  @Autowired private UsuarioService usuarios;
  @Autowired private JwtService jwt;
  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper json;
  @Autowired private JdbcClient jdbc;
  @Autowired private GastoRecurrenteEjecucionService gastos;
  @Autowired private IngresoRecurrenteEjecucionService ingresos;
  @Autowired private MovimientoPresupuestoService presupuesto;
  @PersistenceContext private EntityManager entityManager;

  @MockitoSpyBean private GastoRecurrenteEjecucionIntentoRepository intentosGasto;
  @MockitoSpyBean private IngresoRecurrenteEjecucionIntentoRepository intentosIngreso;
  @MockitoSpyBean private NotificacionRepository notificaciones;
  @MockitoSpyBean private GastoRecurrenteEjecucionIntentoService ejecutarGasto;

  @Test
  void laInsuficienciaDeFondosConservaElMotivoFuncionalYEsRecuperable() throws Exception {
    var caso = preparar(Tipo.GASTO);
    var antes = finanzas(caso);
    assertThat(procesar(caso, VENCIMIENTO)).isZero();

    comprobarFalloPersistido(caso);
    assertThat(finanzas(caso)).isEqualTo(antes);
    assertThat(obligacion(caso)).containsEntry("ultimo_error", SIN_FONDOS);
    assertThat(intentos(caso).getFirst()).containsEntry("error", SIN_FONDOS);
    assertThat(historialGasto(caso)).contains(SIN_FONDOS);
    assertThat(avisosRest(caso)).contains(SIN_FONDOS);

    aportarFondos(caso, "50");
    recuperarYComprobar(caso);
  }

  @ParameterizedTest
  @EnumSource(Tipo.class)
  void unFalloTecnicoRevierteLaOperacionYSoloExponeUnMensajeSeguro(Tipo tipo) throws Exception {
    var caso = preparar(tipo);
    if (tipo == Tipo.GASTO) aportarFondos(caso, "50");
    var antes = finanzas(caso);
    var inyectado = fallarAlGuardarElExito(caso);

    assertThat(catchThrowable(() -> procesar(caso, VENCIMIENTO))).isInstanceOf(RuntimeException.class);
    assertThat(inyectado).isTrue();
    comprobarFalloPersistido(caso);
    assertThat(finanzas(caso)).isEqualTo(antes);

    var errorObligacion = (String) obligacion(caso).get("ultimo_error");
    var errorIntento = (String) intentos(caso).getFirst().get("error");
    var mensajeAviso = (String) avisos(caso).getFirst().get("mensaje");
    String respuestaAvisos = avisosRest(caso);
    String respuestaHistorial = tipo == Tipo.GASTO ? historialGasto(caso) : null;

    recuperarYComprobar(caso);
    String esperado = tipo == Tipo.GASTO ? ERROR_GASTO : ERROR_INGRESO;
    assertAll(
        () -> assertThat(errorObligacion).as("último error de la obligación").isEqualTo(esperado),
        () -> assertThat(errorIntento).as("error del intento").isEqualTo(esperado),
        () -> assertThat(mensajeAviso).as("notificación persistida").isNotBlank().doesNotContain(DETALLE_INTERNO),
        () -> assertThat(respuestaAvisos).as("notificaciones REST").contains(esperado)
            .doesNotContain(DETALLE_INTERNO, DETALLE_CAUSA),
        () -> {
          if (tipo == Tipo.GASTO) {
            assertThat(respuestaHistorial).as("historial REST").contains(esperado)
                .doesNotContain(DETALLE_INTERNO, DETALLE_CAUSA);
          }
        });
  }

  @ParameterizedTest
  @EnumSource(Tipo.class)
  void unFalloAlGuardarElAvisoRevierteElRegistroYExigeUnDiagnosticoSeguro(Tipo tipo) throws Exception {
    var caso = preparar(tipo);
    if (tipo == Tipo.GASTO) aportarFondos(caso, "50");
    var antes = finanzas(caso);
    var obligacionAnterior = obligacion(caso);
    var falloFinanciero = fallarAlGuardarElExito(caso);
    var falloRegistro = new AtomicBoolean();
    doAnswer(invocacion -> {
      entityManager.flush();
      assertThat(intentos(caso)).singleElement().satisfies(fila ->
          assertThat(fila).containsEntry("resultado", "FALLIDO"));
      assertThat(obligacion(caso)).containsEntry("numero_intentos", 1);
      falloRegistro.set(true);
      throw new IllegalStateException(DETALLE_REGISTRO);
    }).when(notificaciones).save(argThat((Notificacion aviso) ->
        aviso != null && aviso.getTipo().name().equals(tipo.avisoFallido())));

    var logger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    var capturador = new ListAppender<ILoggingEvent>();
    capturador.start();
    logger.addAppender(capturador);
    try {
      assertThat(catchThrowable(() -> procesar(caso, VENCIMIENTO))).isInstanceOf(RuntimeException.class);
    } finally {
      logger.detachAppender(capturador);
      capturador.stop();
    }

    assertThat(falloFinanciero).isTrue();
    assertThat(falloRegistro).isTrue();
    assertThat(finanzas(caso)).isEqualTo(antes);
    assertThat(obligacion(caso)).isEqualTo(obligacionAnterior);
    assertThat(intentos(caso)).isEmpty();
    assertThat(avisos(caso)).isEmpty();
    mvc.perform(get("/api/notificaciones").header("Authorization", caso.bearer()))
        .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));

    assertThat(procesar(caso, VENCIMIENTO.plusDays(1))).isOne();
    assertThat(movimientosRecurrentes(caso)).isOne();
    assertThat(intentos(caso)).singleElement().satisfies(fila ->
        assertThat(fila).containsEntry("resultado", "EJECUTADO"));
    assertThat(procesar(caso, VENCIMIENTO.plusDays(2))).isZero();
    assertThat(movimientosRecurrentes(caso)).isOne();

    var errores = capturador.list.stream().filter(e -> e.getLevel().isGreaterOrEqual(ch.qos.logback.classic.Level.ERROR))
        .filter(e -> e.getThreadName().equals(Thread.currentThread().getName()))
        .map(e -> e.getFormattedMessage() + (e.getThrowableProxy() == null ? "" :
            ThrowableProxyUtil.asString(e.getThrowableProxy()))).toList();
    assertThat(errores).as("diagnóstico del fallo de registro").isNotEmpty()
        .allSatisfy(error -> assertThat(error).doesNotContain(DETALLE_REGISTRO, DETALLE_INTERNO, DETALLE_CAUSA));
    assertThat(errores).anySatisfy(error -> assertThat(error)
        .contains("fase=registro_fallo_" + tipo.sufijo, "id=" + caso.obligacion(), "IllegalStateException"));
  }

  @ParameterizedTest
  @EnumSource(Tipo.class)
  void unaLecturaRestNoDebeRevelarErroresHistoricosNiModificarSusFilas(Tipo tipo) throws Exception {
    var caso = preparar(tipo);
    String errorLegado = tipo == Tipo.GASTO ? SIN_FONDOS + " " + DETALLE_LEGADO : DETALLE_LEGADO;
    prepararFalloHistorico(caso, errorLegado);
    var obligacionOriginal = obligacion(caso);
    var intentosOriginales = intentos(caso);
    var avisosOriginales = avisos(caso);
    var antes = finanzas(caso);

    String respuestaAvisos = avisosRest(caso);
    String respuestaHistorial = tipo == Tipo.GASTO ? historialGasto(caso) : null;

    assertAll(
        () -> assertThat(obligacion(caso)).isEqualTo(obligacionOriginal),
        () -> assertThat(intentos(caso)).isEqualTo(intentosOriginales),
        () -> assertThat(avisos(caso)).isEqualTo(avisosOriginales),
        () -> assertThat(finanzas(caso)).isEqualTo(antes),
        () -> assertThat(respuestaAvisos).as("notificaciones históricas REST").doesNotContain(DETALLE_LEGADO, SIN_FONDOS)
            .contains(tipo == Tipo.GASTO ? ERROR_GASTO : ERROR_INGRESO),
        () -> {
          if (tipo == Tipo.GASTO) {
            assertThat(respuestaHistorial).as("historial REST de intentos antiguos")
                .doesNotContain(DETALLE_LEGADO, SIN_FONDOS).contains(ERROR_GASTO);
          }
        });
  }

  @Test
  void conservaElMotivoFuncionalHistoricoExactoSinReutilizarElTextoDelAviso() throws Exception {
    var caso = preparar(Tipo.GASTO);
    prepararFalloHistorico(caso, SIN_FONDOS);
    var avisosOriginales = avisos(caso);

    assertThat(historialGasto(caso)).contains(SIN_FONDOS);
    assertThat(avisosRest(caso)).contains(SIN_FONDOS).doesNotContain(DETALLE_LEGADO);
    assertThat(avisos(caso)).isEqualTo(avisosOriginales);
  }

  @ParameterizedTest
  @EnumSource(Tipo.class)
  void unAvisoDeFalloConUnTipoIncompatibleUsaElMensajeDelTipoDeclarado(Tipo tipoAviso) throws Exception {
    Tipo tipoAsociacion = tipoAviso == Tipo.GASTO ? Tipo.INGRESO : Tipo.GASTO;
    var caso = preparar(tipoAsociacion);
    long intento = guardarIntentoHistorico(caso, "FALLIDO", SIN_FONDOS);
    long id = guardarAviso(caso.usuario(), caso, intento, tipoAviso.avisoFallido(), TITULO_LEGADO, DETALLE_LEGADO, 1);
    var antes = avisos(caso);

    var respuesta = avisoUnico(caso.bearer(), id);
    assertThat(avisos(caso)).isEqualTo(antes);
    assertAll(
        () -> comprobarFalloGenerico(respuesta, tipoAviso),
        () -> assertThat(respuesta.path("ejecucionId").isNull()).isTrue(),
        () -> assertThat(respuesta.path("intentoId").isNull()).isTrue(),
        () -> assertThat(respuesta.path("nombreRecurrencia").isNull()).isTrue());
  }

  void unAvisoDeFalloSoloExponeLasReferenciasAcreditadas(Vinculo vinculo) throws Exception {
    var titular = titularAutenticado();
    var otroTitular = vinculo == Vinculo.INTENTO_OTRA_EJECUCION ? titular : titularAutenticado();
    var propia = preparar(Tipo.GASTO, titular, "Configuración propia M4");
    var otra = preparar(Tipo.GASTO, otroTitular, NOMBRE_AJENO);
    long intentoIncompatible = guardarIntentoHistorico(otra, "FALLIDO", SIN_FONDOS);
    var ejecucion = vinculo == Vinculo.EJECUCION_AJENA ? otra : propia;
    long id = guardarAviso(titular.id(), ejecucion, intentoIncompatible, Tipo.GASTO.avisoFallido(),
        TITULO_LEGADO, DETALLE_LEGADO, 1);
    var avisosPropios = avisos(propia);
    var intentosOtros = intentos(otra);

    Map<String, Object> avisoAjeno = null;
    if (otroTitular.id() != titular.id()) {
      long revision = guardarAviso(otroTitular.id(), otra, null, REVISION, "Revisión propia", "Revisión legítima", 2);
      var antes = avisos(otra);
      var respuestaAjena = avisoUnico(otroTitular.bearer(), revision);
      assertThat(respuestaAjena.path("ejecucionId").asLong()).isEqualTo(otra.obligacion());
      assertThat(respuestaAjena.path("nombreRecurrencia").asString()).isEqualTo(NOMBRE_AJENO);
      assertThat(respuestaAjena.path("intentoId").isNull()).isTrue();
      assertThat(avisos(otra)).isEqualTo(antes);
      avisoAjeno = antes.getFirst();
    }
    var respuesta = avisoUnico(titular.bearer(), id);
    assertThat(avisos(propia)).isEqualTo(avisosPropios);
    assertThat(intentos(otra)).isEqualTo(intentosOtros);
    if (avisoAjeno != null) assertThat(avisos(otra)).containsExactly(avisoAjeno);
    assertAll(
        () -> comprobarFalloGenerico(respuesta, Tipo.GASTO),
        () -> assertThat(respuesta.path("intentoId").isNull()).isTrue(),
        () -> assertThat(respuesta.toString()).doesNotContain(NOMBRE_AJENO, "configuracionId", "gastoRecurrenteId"),
        () -> {
          if (vinculo == Vinculo.EJECUCION_AJENA) {
            assertThat(respuesta.path("ejecucionId").isNull()).isTrue();
            assertThat(respuesta.path("nombreRecurrencia").isNull()).isTrue();
          } else {
            assertThat(respuesta.path("ejecucionId").asLong()).isEqualTo(propia.obligacion());
            assertThat(respuesta.path("nombreRecurrencia").asString()).isEqualTo("Configuración propia M4");
          }
        });
  }

  void laRecuperacionYLaRevisionTampocoExponenRelacionesAjenas(String tipoAviso) throws Exception {
    var titular = titularAutenticado();
    var otroTitular = titularAutenticado();
    var propia = preparar(Tipo.GASTO, titular, "Configuración propia M4");
    var otra = preparar(Tipo.GASTO, otroTitular, NOMBRE_AJENO);
    Long intento = tipoAviso.equals(REVISION) ? null : guardarIntentoHistorico(otra, "EJECUTADO", null);
    long id = guardarAviso(titular.id(), otra, intento, tipoAviso, TITULO_LEGADO, DETALLE_LEGADO, 1);
    var antes = avisos(propia);

    mvc.perform(get("/api/notificaciones").header("Authorization", otroTitular.bearer()))
        .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    var respuesta = avisoUnico(titular.bearer(), id);
    assertThat(avisos(propia)).isEqualTo(antes);
    assertAll(
        () -> assertThat(respuesta.path("tipo").asString()).isEqualTo(tipoAviso),
        () -> assertThat(respuesta.path("ejecucionId").isNull()).isTrue(),
        () -> assertThat(respuesta.path("intentoId").isNull()).isTrue(),
        () -> assertThat(respuesta.path("nombreRecurrencia").isNull()).isTrue(),
        () -> assertThat(respuesta.toString()).doesNotContain(NOMBRE_AJENO, TITULO_LEGADO, DETALLE_LEGADO));
  }

  @Test
  void unaListaMixtaMantieneOrdenLecturaYRevisionSinIntento() throws Exception {
    var titular = titularAutenticado();
    var gasto = preparar(Tipo.GASTO, titular, "Gasto de la lista mixta");
    var ingreso = preparar(Tipo.INGRESO, titular, "Ingreso de la lista mixta");
    long intento = guardarIntentoHistorico(gasto, "FALLIDO", SIN_FONDOS);
    long fallo = guardarAviso(titular.id(), gasto, intento, Tipo.GASTO.avisoFallido(), TITULO_LEGADO, DETALLE_LEGADO, 1);
    long revision = guardarAviso(titular.id(), ingreso, null, REVISION, "Revisión legítima", "Sin intento", 2);
    var antes = avisos(gasto);

    mvc.perform(get("/api/notificaciones").header("Authorization", titular.bearer()))
        .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2))
        .andExpect(jsonPath("$[0].id").value(revision)).andExpect(jsonPath("$[0].intentoId").isEmpty())
        .andExpect(jsonPath("$[0].titulo").value("Revisión legítima"))
        .andExpect(jsonPath("$[0].mensaje").value("Sin intento"))
        .andExpect(jsonPath("$[1].id").value(fallo)).andExpect(jsonPath("$[1].intentoId").value(intento));
    assertThat(avisos(gasto)).isEqualTo(antes);
    comprobarNoLeidas(titular, 2);

    var ajeno = titularAutenticado();
    mvc.perform(patch("/api/notificaciones/{id}/leer", revision).header("Authorization", ajeno.bearer()))
        .andExpect(status().isNotFound());
    assertThat(avisos(gasto)).isEqualTo(antes);
    mvc.perform(patch("/api/notificaciones/{id}/leer", revision).header("Authorization", titular.bearer()))
        .andExpect(status().isOk());
    comprobarNoLeidas(titular, 1);
    var despues = avisos(gasto);
    assertThat(despues.getFirst()).isEqualTo(antes.getFirst());
    assertThat(despues.getLast()).containsEntry("leida", true).doesNotContainEntry("fecha_lectura", null);
    var revisionAnterior = new java.util.LinkedHashMap<>(antes.getLast());
    revisionAnterior.put("leida", true);
    revisionAnterior.put("fecha_lectura", despues.getLast().get("fecha_lectura"));
    assertThat(despues.getLast()).isEqualTo(revisionAnterior);
  }

  @Test
  void unAccesorSqlStateDefectuosoNoImpideRegistrarNiPropagarElFalloOriginal() throws Exception {
    var caso = preparar(Tipo.GASTO);
    var antes = finanzas(caso);
    var original = new IllegalStateException(DETALLE_INTERNO, new SQLException() {
      @Override
      public String getSQLState() {
        throw new IllegalStateException(DETALLE_CAUSA);
      }
    });
    doAnswer(invocacion -> { throw original; }).when(ejecutarGasto).intentarEjecutar(caso.obligacion(), VENCIMIENTO);

    var capturador = new ListAppender<ILoggingEvent>();
    var logger = (Logger) LoggerFactory.getLogger(GastoRecurrenteEjecucionService.class);
    capturador.start();
    logger.addAppender(capturador);
    Throwable recibido;
    try {
      recibido = catchThrowable(() -> procesar(caso, VENCIMIENTO));
    } finally {
      logger.detachAppender(capturador);
      capturador.stop();
    }
    assertAll(
        () -> assertThat(recibido).isSameAs(original),
        () -> comprobarFalloPersistido(caso),
        () -> assertThat(finanzas(caso)).isEqualTo(antes),
        () -> assertThat(capturador.list).singleElement().satisfies(log ->
            assertThat(textoLog(log)).contains("fase=ejecucion_gasto", "sqlstate=-")
                .doesNotContain(DETALLE_INTERNO, DETALLE_CAUSA)));
  }

  private JsonNode avisoUnico(String bearer, long id) throws Exception {
    var respuesta = mvc.perform(get("/api/notificaciones").header("Authorization", bearer))
        .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].id").value(id)).andReturn().getResponse();
    return json.readTree(respuesta.getContentAsByteArray()).get(0);
  }

  private void comprobarNoLeidas(Titular titular, int numero) throws Exception {
    mvc.perform(get("/api/notificaciones/no-leidas/count").header("Authorization", titular.bearer()))
        .andExpect(status().isOk()).andExpect(jsonPath("$").value(numero));
  }

  private static void comprobarFalloGenerico(JsonNode aviso, Tipo tipo) {
    String nombre = tipo == Tipo.GASTO ? "Gasto" : "Ingreso";
    assertAll(
        () -> assertThat(aviso.path("tipo").asString()).isEqualTo(tipo.avisoFallido()),
        () -> assertThat(aviso.path("tipoRecurrencia").asString()).isEqualTo(tipo.name()),
        () -> assertThat(aviso.path("titulo").asString()).isEqualTo(nombre + " recurrente pendiente"),
        () -> assertThat(aviso.path("mensaje").asString()).contains(tipo == Tipo.GASTO ? ERROR_GASTO : ERROR_INGRESO),
        () -> assertThat(aviso.toString()).doesNotContain(TITULO_LEGADO, DETALLE_LEGADO, SIN_FONDOS));
  }

  private long guardarAviso(long titular, Caso ejecucion, Long intento, String tipo, String titulo,
      String mensaje, int minuto) {
    var sufijo = ejecucion.tipo().sufijo;
    return jdbc.sql("INSERT INTO notificaciones (usuario_id, ejecucion_" + sufijo + "_id, intento_" + sufijo
        + "_id, tipo, titulo, mensaje, fecha_creacion) "
        + "VALUES (:titular, :ejecucion, :intento, :tipo, :titulo, :mensaje, :fecha) RETURNING id")
        .param("titular", titular).param("ejecucion", ejecucion.obligacion()).param("intento", intento)
        .param("tipo", tipo).param("titulo", titulo).param("mensaje", mensaje)
        .param("fecha", VENCIMIENTO.atTime(1, minuto)).query(Long.class).single();
  }

  @Test
  void unErrorRealDePostgresSoloExponeDiagnosticoControladoEnLosLogsDeRecurrencias(TestReporter informe) throws Exception {
    var caso = preparar(Tipo.GASTO);
    aportarFondos(caso, "50");
    var antes = finanzas(caso);
    jdbc.sql("""
        CREATE FUNCTION fallo_sql_m4() RETURNS trigger LANGUAGE plpgsql AS $$
        BEGIN
          RAISE EXCEPTION '%s' USING ERRCODE = 'P0001';
        END;
        $$
        """.formatted(DETALLE_SQL)).update();
    var logger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    var capturador = new ListAppender<ILoggingEvent>();
    capturador.start();
    logger.addAppender(capturador);
    try {
      jdbc.sql("""
          CREATE TRIGGER fallo_sql_m4 BEFORE INSERT ON gastos_recurrentes_ejecuciones_intentos
          FOR EACH ROW WHEN (NEW.ejecucion_id = %d AND NEW.resultado = 'EJECUTADO')
          EXECUTE FUNCTION fallo_sql_m4()
          """.formatted(caso.obligacion())).update();
      assertThat(catchThrowable(() -> procesar(caso, VENCIMIENTO))).isInstanceOf(RuntimeException.class);
    } finally {
      logger.detachAppender(capturador);
      capturador.stop();
      jdbc.sql("DROP TRIGGER IF EXISTS fallo_sql_m4 ON gastos_recurrentes_ejecuciones_intentos").update();
      jdbc.sql("DROP FUNCTION fallo_sql_m4()").update();
    }

    comprobarFalloPersistido(caso);
    assertThat(finanzas(caso)).isEqualTo(antes);
    assertAll(
        () -> assertThat(obligacion(caso)).containsEntry("ultimo_error", ERROR_GASTO),
        () -> assertThat(intentos(caso).getFirst()).containsEntry("error", ERROR_GASTO),
        () -> assertThat(avisos(caso).getFirst().get("mensaje").toString()).contains(ERROR_GASTO).doesNotContain(DETALLE_SQL),
        () -> assertThat(historialGasto(caso)).contains(ERROR_GASTO).doesNotContain(DETALLE_SQL),
        () -> assertThat(avisosRest(caso)).contains(ERROR_GASTO).doesNotContain(DETALLE_SQL));

    var logsPropios = capturador.list.stream().filter(e -> e.getLoggerName().startsWith("com.example.demo.")).toList();
    assertThat(logsPropios).anySatisfy(e -> assertThat(e.getFormattedMessage())
        .contains("fase=ejecucion_gasto", "id=" + caso.obligacion(), "sqlstate=P0001"));
    assertThat(logsPropios).allSatisfy(e -> assertThat(textoLog(e)).doesNotContain(DETALLE_SQL));
    var bibliotecasConDetalle = capturador.list.stream().filter(e -> !e.getLoggerName().startsWith("com.example.demo."))
        .filter(e -> textoLog(e).contains(DETALLE_SQL)).map(ILoggingEvent::getLoggerName).distinct().toList();
    informe.publishEntry("Bibliotecas que registraron el marcador SQL sintético", bibliotecasConDetalle.toString());
    recuperarYComprobar(caso);
  }

  private void prepararFalloHistorico(Caso caso, String error) {
    var tipo = caso.tipo();
    jdbc.sql("UPDATE " + tipo.tabla + "_ejecuciones SET numero_intentos = 1, "
        + "fecha_ultimo_intento = :fecha, ultimo_error = :error WHERE id = :id")
        .param("id", caso.obligacion()).param("fecha", VENCIMIENTO.atStartOfDay()).param("error", error)
        .update();
    long intento = guardarIntentoHistorico(caso, "FALLIDO", error);
    jdbc.sql("INSERT INTO notificaciones (usuario_id, ejecucion_" + tipo.sufijo + "_id, intento_" + tipo.sufijo
        + "_id, tipo, titulo, mensaje) VALUES (:usuario, :ejecucion, :intento, :tipo, 'Aviso histórico', :mensaje)")
        .param("usuario", caso.usuario()).param("ejecucion", caso.obligacion()).param("intento", intento)
        .param("tipo", tipo.avisoFallido()).param("mensaje", "Detalle histórico " + DETALLE_LEGADO).update();
  }

  private long guardarIntentoHistorico(Caso caso, String resultado, String error) {
    return jdbc.sql("INSERT INTO " + caso.tipo().tabla + "_ejecuciones_intentos "
        + "(ejecucion_id, fecha_intento, resultado, error) VALUES (:id, :fecha, :resultado, :error) RETURNING id")
        .param("id", caso.obligacion()).param("fecha", VENCIMIENTO.atStartOfDay()).param("error", error)
        .param("resultado", resultado).query(Long.class).single();
  }

  private static String textoLog(ILoggingEvent e) {
    return e.getFormattedMessage() + (e.getThrowableProxy() == null ? "" : ThrowableProxyUtil.asString(e.getThrowableProxy()));
  }

  private AtomicBoolean fallarAlGuardarElExito(Caso caso) {
    var inyectado = new AtomicBoolean();
    if (caso.tipo() == Tipo.GASTO) {
      doAnswer(invocacion -> fallarTrasEscrituraFinanciera(caso, inyectado)).when(intentosGasto)
          .save(argThat((GastoRecurrenteEjecucionIntento intento) -> intento != null && !inyectado.get()
              && intento.getResultado() == ResultadoGastoRecurrenteIntento.EJECUTADO
              && caso.obligacion() == intento.getEjecucion().getId()));
    } else {
      doAnswer(invocacion -> fallarTrasEscrituraFinanciera(caso, inyectado)).when(intentosIngreso)
          .save(argThat((IngresoRecurrenteEjecucionIntento intento) -> intento != null && !inyectado.get()
              && intento.getResultado() == ResultadoIngresoRecurrenteIntento.EJECUTADO
              && caso.obligacion() == intento.getEjecucion().getId()));
    }
    return inyectado;
  }

  private Object fallarTrasEscrituraFinanciera(Caso caso, AtomicBoolean inyectado) {
    entityManager.flush();
    assertThat(movimientosRecurrentes(caso)).isOne();
    if (caso.tipo() == Tipo.GASTO) {
      assertThat(filasUsuario("movimientos_presupuesto", caso)).singleElement().satisfies(fila ->
          assertThat(fila).containsEntry("tipo", "ASIGNACION").containsEntry("importe", dinero("30")));
    }
    inyectado.set(true);
    throw new IllegalStateException(DETALLE_INTERNO, new IllegalArgumentException(DETALLE_CAUSA));
  }

  private void comprobarFalloPersistido(Caso caso) {
    assertThat(obligacion(caso)).containsEntry("estado", "PENDIENTE").containsEntry("numero_intentos", 1)
        .containsEntry("movimiento_id", null).containsEntry("fecha_ejecucion", null)
        .doesNotContainEntry("fecha_ultimo_intento", null);
    assertThat(intentos(caso)).singleElement().satisfies(fila -> assertThat(fila)
        .containsEntry("resultado", "FALLIDO").containsEntry("ejecucion_id", caso.obligacion())
        .doesNotContainEntry("fecha_intento", null));
    assertThat(avisos(caso)).singleElement().satisfies(fila -> assertThat(fila)
        .containsEntry("tipo", caso.tipo().avisoFallido())
        .containsEntry("ejecucion_" + caso.tipo().sufijo + "_id", caso.obligacion())
        .containsEntry("intento_" + caso.tipo().sufijo + "_id", intentos(caso).getFirst().get("id")));
  }

  private void recuperarYComprobar(Caso caso) throws Exception {
    var fallo = intentos(caso).getFirst();
    var avisoFallo = avisos(caso).getFirst();
    assertThat(procesar(caso, VENCIMIENTO.plusDays(1))).isOne();
    assertThat(procesar(caso, VENCIMIENTO.plusDays(2))).isZero();
    assertThat(movimientosRecurrentes(caso)).isOne();
    assertThat(obligacion(caso)).containsEntry("estado", "EJECUTADO").containsEntry("numero_intentos", 2)
        .containsEntry("ultimo_error", null).doesNotContainEntry("movimiento_id", null);
    assertThat(intentos(caso)).satisfiesExactly(
        fila -> assertThat(fila).isEqualTo(fallo),
        fila -> assertThat(fila).containsEntry("resultado", "EJECUTADO").containsEntry("error", null));
    assertThat(avisos(caso)).satisfiesExactly(
        fila -> assertThat(fila).isEqualTo(avisoFallo),
        fila -> assertThat(fila).containsEntry("tipo", caso.tipo().avisoRecuperacion()));
    var recuperacion = avisos(caso).getLast();
    var respuesta = mvc.perform(get("/api/notificaciones").header("Authorization", caso.bearer()))
        .andExpect(status().isOk())
        .andReturn().getResponse();
    int recuperaciones = 0;
    for (var aviso : json.readTree(respuesta.getContentAsByteArray())) {
      if (caso.tipo().avisoRecuperacion().equals(aviso.path("tipo").asString(""))) {
        assertThat(aviso.path("mensaje").asString("")).isEqualTo(recuperacion.get("mensaje"));
        assertThat(aviso.path("titulo").asString("")).isEqualTo(recuperacion.get("titulo"));
        recuperaciones++;
      }
    }
    assertThat(recuperaciones).isOne();
  }

  private Caso preparar(Tipo tipo) {
    String email = "m4-" + UUID.randomUUID() + "@example.test";
    long usuario = usuarios.registrarUsuario(new RegistroUsuarioRequest("Titular M4", email,
        "fixture-" + UUID.randomUUID())).id();
    String nombre = tipo == Tipo.GASTO ? "Gasto sintético M4" : "Ingreso sintético M4";
    return preparar(tipo, new Titular(usuario, "Bearer " + jwt.generarToken(usuario, email)), nombre);
  }

  private Titular titularAutenticado() throws Exception {
    String email = "m4-" + UUID.randomUUID() + "@example.test";
    String clave = "fixture-" + UUID.randomUUID();
    long usuario = usuarios.registrarUsuario(new RegistroUsuarioRequest("Titular M4", email, clave)).id();
    var login = mvc.perform(post("/api/usuarios/login").contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsBytes(Map.of("email", email, "contrasena", clave))))
        .andExpect(status().isOk()).andReturn().getResponse();
    return new Titular(usuario, "Bearer " + json.readTree(login.getContentAsByteArray()).path("token").asString());
  }

  private Caso preparar(Tipo tipo, Titular titular, String nombre) {
    long usuario = titular.id();
    long configuracion;
    if (tipo == Tipo.GASTO) {
      long sobre = jdbc.sql("""
          INSERT INTO sobres (usuario_id, nombre, presupuesto_mensual, prioridad, activo, fecha_creacion)
          VALUES (:usuario, 'Sobre M4', 30, 1, true, :fecha) RETURNING id
          """).param("usuario", usuario).param("fecha", VENCIMIENTO.atStartOfDay()).query(Long.class).single();
      configuracion = jdbc.sql("""
          INSERT INTO gastos_recurrentes (usuario_id, sobre_id, nombre, importe, dia_mes, activo, fecha_creacion, fecha_alta_negocio)
          VALUES (:usuario, :sobre, :nombre, 30, 1, true, CAST(:fecha AS timestamp) AT TIME ZONE 'Europe/Madrid', CAST(:fecha AS date)) RETURNING id
          """).param("usuario", usuario).param("sobre", sobre).param("nombre", nombre).param("fecha", VENCIMIENTO.atStartOfDay())
          .query(Long.class).single();
      assertThat(gastos.generarObligaciones(usuario, VENCIMIENTO)).isOne();
    } else {
      configuracion = jdbc.sql("""
          INSERT INTO ingresos_recurrentes (usuario_id, nombre, importe, dia_mes, activo, fecha_creacion, fecha_alta_negocio)
          VALUES (:usuario, :nombre, 30, 1, true, CAST(:fecha AS timestamp) AT TIME ZONE 'Europe/Madrid', CAST(:fecha AS date)) RETURNING id
          """).param("usuario", usuario).param("nombre", nombre).param("fecha", VENCIMIENTO.atStartOfDay()).query(Long.class).single();
      assertThat(ingresos.generarObligaciones(usuario, VENCIMIENTO)).isOne();
    }
    long obligacion = jdbc.sql("SELECT id FROM " + tipo.tabla + "_ejecuciones WHERE " + tipo.columnaRecurrencia() + " = :id")
        .param("id", configuracion).query(Long.class).single();
    return new Caso(tipo, usuario, configuracion, obligacion, titular.bearer());
  }

  private int procesar(Caso caso, LocalDate fecha) {
    return caso.tipo() == Tipo.GASTO ? gastos.procesarEjecucionesPendientes(caso.usuario(), fecha)
        : ingresos.procesarEjecucionesPendientes(caso.usuario(), fecha);
  }

  private void aportarFondos(Caso caso, String importe) {
    jdbc.sql("""
        INSERT INTO movimientos (usuario_id, tipo, concepto, importe, fecha)
        VALUES (:usuario, 'INGRESO', 'Fondos de prueba M4', :importe, :fecha)
        """).param("usuario", caso.usuario()).param("importe", dinero(importe)).param("fecha", VENCIMIENTO.minusDays(1))
        .update();
  }

  private String historialGasto(Caso caso) throws Exception {
    return mvc.perform(get("/api/gastos-recurrentes/{id}/historial", caso.configuracion())
        .header("Authorization", caso.bearer()))
        .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].resultado").value("FALLIDO"))
        .andExpect(jsonPath("$[0].ejecucionId").value(caso.obligacion()))
        .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
  }

  private String avisosRest(Caso caso) throws Exception {
    return mvc.perform(get("/api/notificaciones").header("Authorization", caso.bearer()))
        .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].tipo").value(caso.tipo().avisoFallido()))
        .andExpect(jsonPath("$[0].ejecucionId").value(caso.obligacion()))
        .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
  }

  private Map<String, Object> obligacion(Caso caso) {
    return jdbc.sql("SELECT * FROM " + caso.tipo().tabla + "_ejecuciones WHERE id = :id")
        .param("id", caso.obligacion()).query().singleRow();
  }

  private List<Map<String, Object>> intentos(Caso caso) {
    return jdbc.sql("SELECT * FROM " + caso.tipo().tabla + "_ejecuciones_intentos WHERE ejecucion_id = :id ORDER BY id")
        .param("id", caso.obligacion()).query().listOfRows();
  }

  private List<Map<String, Object>> avisos(Caso caso) {
    return filasUsuario("notificaciones", caso);
  }

  private List<Map<String, Object>> filasUsuario(String tabla, Caso caso) {
    return jdbc.sql("SELECT * FROM " + tabla + " WHERE usuario_id = :usuario ORDER BY id")
        .param("usuario", caso.usuario()).query().listOfRows();
  }

  private long movimientosRecurrentes(Caso caso) {
    return jdbc.sql("SELECT count(*) FROM movimientos WHERE usuario_id = :usuario AND "
        + caso.tipo().columnaRecurrencia() + " = :id").param("usuario", caso.usuario())
        .param("id", caso.configuracion()).query(Long.class).single();
  }

  private Finanzas finanzas(Caso caso) {
    return new Finanzas(filasUsuario("movimientos", caso), filasUsuario("movimientos_presupuesto", caso),
        presupuesto.consultarSaldos(caso.usuario()));
  }

  private static BigDecimal dinero(String cantidad) {
    return new BigDecimal(cantidad).setScale(2);
  }

  private enum Tipo {
    GASTO("gastos_recurrentes", "gasto"),
    INGRESO("ingresos_recurrentes", "ingreso");

    private final String tabla;
    private final String sufijo;

    Tipo(String tabla, String sufijo) {
      this.tabla = tabla;
      this.sufijo = sufijo;
    }

    String columnaRecurrencia() {
      return sufijo + "_recurrente_id";
    }

    String avisoFallido() {
      return name() + "_RECURRENTE_FALLIDO";
    }

    String avisoRecuperacion() {
      return name() + "_RECURRENTE_RECUPERADO";
    }
  }

  private record Caso(Tipo tipo, long usuario, long configuracion, long obligacion, String bearer) {
    @Override
    public String toString() {
      return tipo + " " + obligacion;
    }
  }

  enum Vinculo {
    INTENTO_OTRA_EJECUCION, INTENTO_AJENO, EJECUCION_AJENA
  }

  private record Titular(long id, String bearer) {
    @Override
    public String toString() {
      return "Titular " + id;
    }
  }

  private record Finanzas(List<Map<String, Object>> movimientos, List<Map<String, Object>> partidas,
      SaldosPresupuesto saldos) {}
}

@SpringBootTest(properties = "spring.flyway.target=17")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@IsolatedPostgres
class MensajesFallosRecurrentesV17Tests {

  @Autowired private ApplicationContext contexto;
  private MensajesFallosRecurrentesTests escenario;

  @BeforeEach
  void prepararEscenarioHistorico() {
    escenario = new MensajesFallosRecurrentesTests();
    contexto.getAutowireCapableBeanFactory().autowireBean(escenario);
  }

  @ParameterizedTest
  @EnumSource(MensajesFallosRecurrentesTests.Vinculo.class)
  void unAvisoDeFalloSoloExponeLasReferenciasAcreditadas(MensajesFallosRecurrentesTests.Vinculo vinculo) throws Exception {
    escenario.unAvisoDeFalloSoloExponeLasReferenciasAcreditadas(vinculo);
  }

  @ParameterizedTest
  @ValueSource(strings = {"GASTO_RECURRENTE_RECUPERADO", MensajesFallosRecurrentesTests.REVISION})
  void laRecuperacionYLaRevisionTampocoExponenRelacionesAjenas(String tipoAviso) throws Exception {
    escenario.laRecuperacionYLaRevisionTampocoExponenRelacionesAjenas(tipoAviso);
  }
}
