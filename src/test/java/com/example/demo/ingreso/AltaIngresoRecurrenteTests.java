package com.example.demo.ingreso;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.Answers.CALLS_REAL_METHODS;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockStatic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.example.demo.CicloRecurrenteUsuario;
import com.example.demo.ingreso.dto.IngresoRequest;
import com.example.demo.ingreso.dto.IngresoResponse;
import com.example.demo.presupuesto.MovimientoPresupuestoService;
import com.example.demo.presupuesto.MovimientoPresupuestoService.SaldosPresupuesto;
import com.example.demo.seguridad.JwtService;
import com.example.demo.sobre.SobreService;
import com.example.demo.sobre.dto.CrearSobreRequest;
import com.example.demo.support.EjecutorConcurrente;
import com.example.demo.support.IsolatedPostgres;
import com.example.demo.usuario.UsuarioService;
import com.example.demo.usuario.dto.RegistroUsuarioRequest;

import jakarta.servlet.ServletException;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = "spring.datasource.hikari.connection-init-sql=SET statement_timeout = '30s'")
@IsolatedPostgres
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class AltaIngresoRecurrenteTests {

  private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
  private static final LocalDate PERIODO = LocalDate.of(2026, 2, 1);
  private static final LocalDate ALTA = PERIODO.withDayOfMonth(10);
  private static final LocalDate RECUPERACION = ALTA.plusDays(1);
  private static final int LIMITE_SEGUNDOS = 12;
  private static final String NOMBRE = "Ingreso de prueba A6";
  private static final BigDecimal IMPORTE = new BigDecimal("100.00");
  private static final BigDecimal PRESUPUESTO = new BigDecimal("60.00");
  private static final String FALLO_GENERACION = "Fallo sintético antes de insertar la obligación inicial";
  private static final String FALLO_CONFIRMACION = "Fallo sintético antes de confirmar la obligación inicial";
  private static final String ERROR_SEGURO = "No se pudo ejecutar el ingreso recurrente.";
  private static final String FALLO_ABONO = "Fallo sintético después de escribir el abono inicial";

  @Autowired private UsuarioService usuarios;
  @Autowired private JwtService jwt;
  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper json;
  @Autowired private JdbcClient jdbc;
  @Autowired private SobreService sobres;
  @Autowired private MovimientoPresupuestoService presupuesto;
  @Autowired private CicloRecurrenteUsuario ciclo;
  @MockitoSpyBean private IngresoRepository configuraciones;
  @MockitoSpyBean private IngresoRecurrenteEjecucionRepository obligaciones;
  @MockitoSpyBean private IngresoRecurrenteEjecucionIntentoRepository intentos;
  @MockitoSpyBean private IngresoRecurrenteEjecucionService ejecuciones;

  private Long usuarioId;
  private String autorizacion;

  @BeforeEach
  void prepararUsuarioYFijarFechaDeCreacion() {
    String email = "alta-recurrente-" + UUID.randomUUID() + "@example.test";
    usuarioId = usuarios.registrarUsuario(new RegistroUsuarioRequest(
        "Alta recurrente sintética", email, "contrasena-sintetica")).id();
    autorizacion = "Bearer " + jwt.generarToken(usuarioId, email);

    // La fecha de creación la genera PostgreSQL. Se fija en la misma transacción del INSERT sintético.
    doAnswer(invocacion -> {
      IngresoRecurrente guardado = configuraciones.saveAndFlush(invocacion.getArgument(0));
      assertThat(jdbc.sql("UPDATE ingresos_recurrentes SET fecha_creacion = :fecha WHERE id = :id")
          .param("fecha", ALTA.atStartOfDay()).param("id", guardado.getId()).update()).isOne();
      return guardado;
    }).when(configuraciones).save(argThat((IngresoRecurrente ingreso) ->
        ingreso != null && NOMBRE.equals(ingreso.getNombre()) && usuarioId.equals(ingreso.getUsuario().getId())));
  }

  @Test
  void unFalloAlGenerarLaObligacionInicialDebeRevertirLaConfiguracion() {
    var antes = leerEstado();
    var terminacion = new AtomicInteger(-1);
    doAnswer(invocacion -> {
      comprobarConfiguracion(leerConfiguraciones().getFirst(), null);
      assertThat(leerObligaciones()).isEmpty();
      registrarTerminacion(terminacion, () -> {});
      throw new IllegalStateException(FALLO_GENERACION);
    }).when(obligaciones).save(argThat(this::esObligacionInicial));

    comprobarRollbackDelAlta(antes, terminacion, FALLO_GENERACION);
  }

  @Test
  void unFalloAntesDelCommitDebeRevertirLaObligacionInsertadaYSuConfiguracion() {
    var antes = leerEstado();
    var terminacion = new AtomicInteger(-1);
    doAnswer(invocacion -> {
      IngresoRecurrenteEjecucion guardada = obligaciones.saveAndFlush(invocacion.getArgument(0));
      registrarTerminacion(terminacion, () -> {
        var configuracion = leerConfiguraciones().getFirst();
        comprobarConfiguracion(configuracion, null);
        assertThat(leerObligaciones()).singleElement().satisfies(fila -> {
          comprobarObligacionPendiente(fila, configuracion.get("id"), 0, null);
          assertThat(fila).containsEntry("id", guardada.getId());
        });
        throw new IllegalStateException(FALLO_CONFIRMACION);
      });
      return guardada;
    }).when(obligaciones).save(argThat(this::esObligacionInicial));

    comprobarRollbackDelAlta(antes, terminacion, FALLO_CONFIRMACION);
  }

  @Test
  void unFalloDelAbonoDevuelve201YElCicloRecuperaLaMismaObligacionSinDuplicados() throws Exception {
    Long sobreId = prepararSobre();
    var antes = leerEstado();
    var terminacion = new AtomicInteger(-1);
    doAnswer(invocacion -> {
      assertThat(leerMovimientos()).singleElement().satisfies(fila ->
          assertThat(fila).containsEntry("importe", IMPORTE).containsEntry("fecha", ALTA));
      registrarTerminacion(terminacion, () -> {});
      throw new IllegalStateException(FALLO_ABONO);
    }).when(intentos).save(argThat((IngresoRecurrenteEjecucionIntento intento) ->
        intento != null && intento.getResultado() == ResultadoIngresoRecurrenteIntento.EJECUTADO
            && esObligacionInicial(intento.getEjecucion()) && terminacion.get() == -1));

    IngresoResponse alta = enFecha(ALTA, this::enviarAlta);

    assertThat(terminacion.get()).isEqualTo(TransactionSynchronization.STATUS_ROLLED_BACK);
    var pendiente = leerEstado();
    assertThat(pendiente.configuraciones()).hasSize(2);
    comprobarDto(alta, pendiente);
    comprobarConfiguracion(pendiente.configuraciones().getLast(), null);
    var obligacion = pendiente.obligaciones().getFirst();
    assertThat(pendiente.obligaciones()).containsExactly(obligacion);
    comprobarObligacionPendiente(obligacion, alta.id(), 1, ERROR_SEGURO);
    assertThat(obligacion.get("fecha_ultimo_intento")).isNotNull();
    var intento = pendiente.intentos().getFirst();
    assertThat(pendiente.intentos()).containsExactly(intento);
    assertThat(intento).containsEntry("resultado", "FALLIDO").containsEntry("error", ERROR_SEGURO)
        .containsEntry("ejecucion_id", obligacion.get("id"));
    var aviso = pendiente.avisos().getFirst();
    assertThat(pendiente.avisos()).containsExactly(aviso);
    comprobarAviso(aviso, "INGRESO_RECURRENTE_FALLIDO", obligacion, intento,
        "No se pudo ejecutar «" + NOMBRE + "». " + ERROR_SEGURO);
    assertThat(pendiente.movimientos()).isEqualTo(antes.movimientos());
    assertThat(pendiente.asignaciones()).isEqualTo(antes.asignaciones());
    assertThat(pendiente.saldos()).isEqualTo(antes.saldos());

    ejecutarCiclo(RECUPERACION);

    var recuperado = leerEstado();
    comprobarCobro(recuperado, alta.id(), sobreId, RECUPERACION);
    assertThat(recuperado.obligaciones().getFirst()).containsEntry("id", obligacion.get("id"))
        .containsEntry("numero_intentos", 2);
    assertThat(recuperado.intentos()).hasSize(2);
    assertThat(recuperado.intentos().getFirst()).isEqualTo(intento);
    var exito = recuperado.intentos().getLast();
    comprobarIntentoExitoso(exito, recuperado);
    assertThat(recuperado.avisos()).hasSize(2);
    assertThat(recuperado.avisos().getFirst()).isEqualTo(aviso);
    comprobarAviso(recuperado.avisos().getLast(), "INGRESO_RECURRENTE_RECUPERADO", obligacion, exito,
        "El ingreso recurrente «" + NOMBRE + "» se ha registrado correctamente después de 1 intento(s) fallido(s).");

    ejecutarCiclo(RECUPERACION);

    assertThat(leerEstado()).isEqualTo(recuperado);
  }

  @Test
  void elCicloDelMismoUsuarioPuedeEjecutarLaObligacionMientrasElAltaSigueEnCurso() throws Exception {
    Long sobreId = prepararSobre();
    var obligacionConfirmada = new CompletableFuture<Long>();
    var continuarAlta = new CountDownLatch(1);
    doAnswer(invocacion -> {
      obligacionConfirmada.complete(invocacion.getArgument(0));
      assertThat(continuarAlta.await(2L * LIMITE_SEGUNDOS, SECONDS)).as("permiso de continuar el alta").isTrue();
      return invocacion.callRealMethod();
    }).when(ejecuciones).procesarEjecucionInicial(anyLong(), eq(ALTA));

    try (var ejecutor = new EjecutorConcurrente()) {
      var altaEnCurso = ejecutor.submit(() -> {
        try {
          return enFecha(ALTA, this::enviarAlta);
        } catch (Exception | Error fallo) {
          obligacionConfirmada.completeExceptionally(fallo);
          throw fallo;
        }
      });
      try {
        Long obligacionId = obligacionConfirmada.get(LIMITE_SEGUNDOS, SECONDS);
        var antes = leerEstado();
        assertThat(antes.configuraciones()).hasSize(2);
        var configuracion = antes.configuraciones().getLast();
        comprobarConfiguracion(configuracion, null);
        assertThat(antes.obligaciones()).singleElement().satisfies(fila -> {
          comprobarObligacionPendiente(fila, configuracion.get("id"), 0, null);
          assertThat(fila).containsEntry("id", obligacionId);
        });
        assertThat(antes.movimientos()).isEmpty();
        assertThat(antes.asignaciones()).isEmpty();
        assertThat(antes.intentos()).isEmpty();
        assertThat(antes.avisos()).isEmpty();

        ejecutor.submit(() -> {
          ejecutarCiclo(RECUPERACION);
          return null;
        }).get(LIMITE_SEGUNDOS, SECONDS);
        assertThat(altaEnCurso.isDone()).isFalse();
        var trasCiclo = leerEstado();
        comprobarCobro(trasCiclo, (Long) configuracion.get("id"), sobreId, RECUPERACION);
        assertThat(trasCiclo.obligaciones().getFirst()).containsEntry("id", obligacionId)
            .containsEntry("numero_intentos", 1);
        assertThat(trasCiclo.intentos()).singleElement().satisfies(fila -> comprobarIntentoExitoso(fila, trasCiclo));
        assertThat(trasCiclo.avisos()).isEmpty();

        continuarAlta.countDown();
        comprobarDto(altaEnCurso.get(LIMITE_SEGUNDOS, SECONDS), trasCiclo);
        assertThat(leerEstado()).isEqualTo(trasCiclo);
      } finally {
        continuarAlta.countDown();
      }
    }
  }

  @Test
  void elCicloEsperaElCommitConjuntoYAmbosProcesosTerminanSinDuplicados() throws Exception {
    Long sobreId = prepararSobre();
    var antes = leerEstado();
    var altaLista = new CompletableFuture<AltaSinConfirmar>();
    var confirmarAlta = new CountDownLatch(1);
    var terminacion = new AtomicInteger(-1);
    doAnswer(invocacion -> {
      IngresoRecurrenteEjecucion guardada = obligaciones.saveAndFlush(invocacion.getArgument(0));
      registrarTerminacion(terminacion, () -> {
        var configuracion = leerConfiguraciones().getLast();
        comprobarConfiguracion(configuracion, null);
        assertThat(leerObligaciones()).singleElement().satisfies(fila -> {
          comprobarObligacionPendiente(fila, configuracion.get("id"), 0, null);
          assertThat(fila).containsEntry("id", guardada.getId());
        });
        int pid = jdbc.sql("SELECT pg_backend_pid()").query(Integer.class).single();
        altaLista.complete(new AltaSinConfirmar(pid, guardada.getId()));
        try {
          assertThat(confirmarAlta.await(2L * LIMITE_SEGUNDOS, SECONDS)).as("permiso para confirmar el alta").isTrue();
        } catch (InterruptedException ex) {
          Thread.currentThread().interrupt();
          throw new AssertionError("Se interrumpió la espera antes de confirmar el alta", ex);
        }
      });
      return guardada;
    }).when(obligaciones).save(argThat(obligacion ->
        esObligacionInicial(obligacion) && obligacion.getId() == null));

    try (var ejecutor = new EjecutorConcurrente()) {
      var altaEnCurso = ejecutor.submit(() -> {
        try {
          return enFecha(ALTA, this::enviarAlta);
        } catch (Exception | Error fallo) {
          altaLista.completeExceptionally(fallo);
          throw fallo;
        }
      });
      try {
        var altaSinConfirmar = altaLista.get(LIMITE_SEGUNDOS, SECONDS);
        // Ambos procesos usan el mismo día para comprobar los apuntes con independencia de quién abone primero.
        var cicloEnCurso = ejecutor.submit(() -> {
          ejecutarCiclo(ALTA);
          return null;
        });
        await().alias("el ciclo espera el bloqueo financiero del alta")
            .pollInSameThread().atMost(Duration.ofSeconds(LIMITE_SEGUNDOS)).until(() -> {
              assertThat(cicloEnCurso.isDone()).as("ciclo todavía en curso").isFalse();
              return jdbc.sql("""
                  SELECT EXISTS (
                    SELECT 1 FROM pg_stat_activity
                    WHERE datname = current_database() AND :pid = ANY(pg_blocking_pids(pid))
                  )
                  """).param("pid", altaSinConfirmar.pid()).query(Boolean.class).single();
            });
        assertThat(leerEstado()).as("estado visible desde otra conexión antes del commit").isEqualTo(antes);

        confirmarAlta.countDown();
        IngresoResponse alta = altaEnCurso.get(LIMITE_SEGUNDOS, SECONDS);
        cicloEnCurso.get(LIMITE_SEGUNDOS, SECONDS);

        assertThat(terminacion.get()).isEqualTo(TransactionSynchronization.STATUS_COMMITTED);
        var despues = leerEstado();
        comprobarDto(alta, despues);
        comprobarCobro(despues, alta.id(), sobreId, ALTA);
        assertThat(despues.obligaciones().getFirst()).containsEntry("id", altaSinConfirmar.obligacionId())
            .containsEntry("numero_intentos", 1);
        assertThat(despues.intentos()).singleElement().satisfies(fila -> comprobarIntentoExitoso(fila, despues));
        assertThat(despues.avisos()).isEmpty();
      } finally {
        confirmarAlta.countDown();
      }
    }
  }

  private void comprobarRollbackDelAlta(Estado antes, AtomicInteger terminacion, String mensaje) {
    // MockMvc propaga excepciones sin manejador sin pasar por el despacho de error del contenedor.
    assertThatThrownBy(() -> enFecha(ALTA, this::enviarPeticionAlta))
        .isInstanceOf(ServletException.class)
        .hasRootCauseMessage(mensaje);
    assertThat(terminacion.get()).isEqualTo(TransactionSynchronization.STATUS_ROLLED_BACK);
    assertThat(leerEstado()).as("estado persistido tras rechazar el alta").isEqualTo(antes);
  }

  private boolean esObligacionInicial(IngresoRecurrenteEjecucion obligacion) {
    return obligacion != null && PERIODO.equals(obligacion.getPeriodo()) && NOMBRE.equals(obligacion.getNombre())
        && usuarioId.equals(obligacion.getIngresoRecurrente().getUsuario().getId());
  }

  private static void registrarTerminacion(AtomicInteger terminacion, Runnable antesDelCommit) {
    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
      @Override
      public void beforeCommit(boolean soloLectura) {
        antesDelCommit.run();
      }

      @Override
      public void afterCompletion(int estado) {
        terminacion.set(estado);
      }
    });
  }

  private IngresoResponse enviarAlta() throws Exception {
    var respuesta = enviarPeticionAlta().andExpect(status().isCreated()).andReturn().getResponse();
    return json.readValue(respuesta.getContentAsByteArray(), IngresoResponse.class);
  }

  private ResultActions enviarPeticionAlta() throws Exception {
    return mvc.perform(post("/api/ingresos-recurrentes")
        .header(HttpHeaders.AUTHORIZATION, autorizacion).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsBytes(new IngresoRequest(NOMBRE, IMPORTE))));
  }

  private void ejecutarCiclo(LocalDate fecha) throws Exception {
    enFecha(fecha, () -> {
      assertThat(ciclo.procesar(usuarioId, fecha)).isTrue();
      return null;
    });
  }

  private static <T> T enFecha(LocalDate fecha, OperacionEnFecha<T> operacion) throws Exception {
    try (var reloj = mockStatic(LocalDate.class, CALLS_REAL_METHODS)) {
      reloj.when(() -> LocalDate.now(MADRID)).thenReturn(fecha);
      reloj.when(LocalDate::now).thenReturn(fecha);
      return operacion.ejecutar();
    }
  }

  private Long prepararSobre() throws Exception {
    assertThat(jdbc.sql("""
        INSERT INTO ingresos_recurrentes (usuario_id, nombre, importe, dia_mes, activo, fecha_creacion)
        VALUES (:usuario, 'Previsión de otro periodo', 100, 1, true, :creacion)
        """).param("usuario", usuarioId).param("creacion", PERIODO.plusMonths(1).atStartOfDay()).update()).isOne();
    return enFecha(ALTA, () -> sobres.crearSobre(usuarioId,
        new CrearSobreRequest("Sobre de prueba A6", null, null, null, BigDecimal.ZERO, PRESUPUESTO, 1)).id());
  }

  private static void comprobarDto(IngresoResponse dto, Estado estado) {
    assertThat(dto).isEqualTo(new IngresoResponse(
        (Long) estado.configuraciones().getLast().get("id"), NOMBRE, IMPORTE, (short) 1, true, ALTA.atStartOfDay()));
  }

  private static void comprobarConfiguracion(Map<String, Object> fila, LocalDate ultimaEjecucion) {
    assertThat(fila).containsEntry("nombre", NOMBRE).containsEntry("importe", IMPORTE).containsEntry("activo", true)
        .containsEntry("dia_mes", 1).containsEntry("fecha_creacion", ALTA.atStartOfDay())
        .containsEntry("ultima_ejecucion", ultimaEjecucion);
  }

  private static void comprobarObligacionPendiente(Map<String, Object> fila, Object ingresoId, int intentos,
      String error) {
    assertThat(fila).containsEntry("ingreso_recurrente_id", ingresoId).containsEntry("periodo", PERIODO)
        .containsEntry("fecha_programada", ALTA).containsEntry("nombre", NOMBRE).containsEntry("importe", IMPORTE)
        .containsEntry("estado", "PENDIENTE").containsEntry("numero_intentos", intentos)
        .containsEntry("ultimo_error", error).containsEntry("movimiento_id", null).containsEntry("fecha_ejecucion", null);
  }

  private static void comprobarCobro(Estado estado, Long ingresoId, Long sobreId, LocalDate fecha) {
    assertThat(estado.configuraciones()).hasSize(2);
    comprobarConfiguracion(estado.configuraciones().getLast(), fecha);
    assertThat(estado.movimientos()).singleElement().satisfies(fila ->
        assertThat(fila).containsEntry("ingreso_recurrente_id", ingresoId).containsEntry("tipo", "INGRESO")
            .containsEntry("concepto", NOMBRE).containsEntry("importe", IMPORTE)
            .containsEntry("sobre_id", null).containsEntry("fecha", ALTA).containsEntry("periodo_recurrente", PERIODO));
    assertThat(estado.obligaciones()).singleElement().satisfies(fila ->
        assertThat(fila).containsEntry("ingreso_recurrente_id", ingresoId).containsEntry("periodo", PERIODO)
            .containsEntry("estado", "EJECUTADO").containsEntry("ultimo_error", null)
            .containsEntry("movimiento_id", estado.movimientos().getFirst().get("id")));
    assertThat(estado.asignaciones()).singleElement().satisfies(fila ->
        assertThat(fila).containsEntry("sobre_id", sobreId).containsEntry("tipo", "ASIGNACION")
            .containsEntry("concepto", "Asignación mensual 2026-02").containsEntry("importe", PRESUPUESTO)
            .containsEntry("fecha", fecha));
    assertThat(estado.saldos().sinAsignar()).isEqualByComparingTo("40");
    assertThat(estado.saldos().saldosSobres()).isEqualTo(Map.of(sobreId, PRESUPUESTO));
  }

  private static void comprobarIntentoExitoso(Map<String, Object> intento, Estado estado) {
    assertThat(intento).containsEntry("resultado", "EJECUTADO").containsEntry("error", null)
        .containsEntry("ejecucion_id", estado.obligaciones().getFirst().get("id"));
  }

  private static void comprobarAviso(Map<String, Object> aviso, String tipo, Map<String, Object> obligacion,
      Map<String, Object> intento, String mensaje) {
    assertThat(aviso).containsEntry("tipo", tipo).containsEntry("ejecucion_ingreso_id", obligacion.get("id"))
        .containsEntry("intento_ingreso_id", intento.get("id")).containsEntry("mensaje", mensaje);
  }

  private Estado leerEstado() {
    return new Estado(leerConfiguraciones(), leerObligaciones(), leerMovimientos(),
        filas("SELECT * FROM movimientos_presupuesto WHERE usuario_id = :usuario ORDER BY id"),
        filas("""
            SELECT t.* FROM ingresos_recurrentes_ejecuciones_intentos t
            JOIN ingresos_recurrentes_ejecuciones e ON e.id = t.ejecucion_id
            JOIN ingresos_recurrentes i ON i.id = e.ingreso_recurrente_id
            WHERE i.usuario_id = :usuario ORDER BY t.id
            """),
        filas("SELECT * FROM notificaciones WHERE usuario_id = :usuario ORDER BY id"),
        presupuesto.consultarSaldos(usuarioId));
  }

  private List<Map<String, Object>> leerConfiguraciones() {
    return filas("""
        SELECT id, usuario_id, nombre, importe, activo, dia_mes, fecha_creacion, ultima_ejecucion
        FROM ingresos_recurrentes WHERE usuario_id = :usuario ORDER BY id
        """);
  }

  private List<Map<String, Object>> leerObligaciones() {
    return filas("""
        SELECT e.* FROM ingresos_recurrentes_ejecuciones e
        JOIN ingresos_recurrentes i ON i.id = e.ingreso_recurrente_id
        WHERE i.usuario_id = :usuario ORDER BY e.id
        """);
  }

  private List<Map<String, Object>> leerMovimientos() {
    return filas("SELECT * FROM movimientos WHERE usuario_id = :usuario ORDER BY id");
  }

  private List<Map<String, Object>> filas(String consulta) {
    var filas = jdbc.sql(consulta).param("usuario", usuarioId).query().listOfRows();
    filas.forEach(fila -> fila.replaceAll((columna, valor) -> switch (valor) {
      case Date fecha -> fecha.toLocalDate();
      case Timestamp marcaTemporal -> marcaTemporal.toLocalDateTime();
      case null, default -> valor;
    }));
    return filas;
  }

  @FunctionalInterface
  private interface OperacionEnFecha<T> {
    T ejecutar() throws Exception;
  }

  private record Estado(List<Map<String, Object>> configuraciones, List<Map<String, Object>> obligaciones,
      List<Map<String, Object>> movimientos, List<Map<String, Object>> asignaciones, List<Map<String, Object>> intentos,
      List<Map<String, Object>> avisos, SaldosPresupuesto saldos) {}

  private record AltaSinConfirmar(int pid, Long obligacionId) {}
}
