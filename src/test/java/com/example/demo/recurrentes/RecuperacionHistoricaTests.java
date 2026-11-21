package com.example.demo.recurrentes;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.example.demo.CicloRecurrenteUsuario;
import com.example.demo.EjecucionRecurrentesOrquestador;
import com.example.demo.gasto.GastoRecurrente;
import com.example.demo.gasto.GastoRecurrenteEjecucion;
import com.example.demo.gasto.GastoRecurrenteEjecucionIntentoService;
import com.example.demo.gasto.GastoRecurrenteEjecucionService;
import com.example.demo.gasto.GastoRepository;
import com.example.demo.gasto.GastoService;
import com.example.demo.gasto.dto.GastoRequest;
import com.example.demo.ingreso.IngresoRecurrenteEjecucion;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionService;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionIntentoService;
import com.example.demo.ingreso.IngresoService;
import com.example.demo.ingreso.dto.ActualizarIngresoRequest;
import com.example.demo.ingreso.dto.DesactivarIngresoRequest;
import com.example.demo.movimiento.MovimientoService;
import com.example.demo.notificacion.Notificacion;
import com.example.demo.notificacion.NotificacionRepository;
import com.example.demo.notificacion.NotificacionService;
import com.example.demo.notificacion.TipoNotificacion;
import com.example.demo.presupuesto.AsignacionMensualService;
import com.example.demo.presupuesto.MovimientoPresupuestoService;
import com.example.demo.presupuesto.MovimientoPresupuestoService.SaldosPresupuesto;
import com.example.demo.sobre.Sobre;
import com.example.demo.sobre.SobreRepository;
import com.example.demo.sobre.SobreService;
import com.example.demo.support.EjecutorConcurrente;
import com.example.demo.support.IsolatedPostgres;
import com.example.demo.support.RelojPruebas;
import com.example.demo.usuario.UsuarioRepository;
import com.example.demo.usuario.UsuarioService;
import com.example.demo.usuario.dto.RegistroUsuarioRequest;

import jakarta.persistence.EntityManager;

@SpringBootTest
@IsolatedPostgres
@Import(RelojPruebas.Configuracion.class)
class RecuperacionHistoricaTests {

  private static final LocalDate HOY = LocalDate.of(2026, 4, 10);
  private static final LocalDate INICIO = LocalDate.of(2026, 1, 15);
  private static final LocalDate FEBRERO = LocalDate.of(2026, 2, 1);
  private static final LocalDate MARZO = FEBRERO.plusMonths(1);
  private static final LocalDate ABRIL = MARZO.plusMonths(1);
  private static final LocalDate MAYO = ABRIL.plusMonths(1);
  private static final List<LocalDate> VENCIDOS = List.of(FEBRERO, MARZO, ABRIL);
  private static final String NOMBRE_INGRESO = "Ingreso anterior";
  private static final String NOMBRE_GASTO = "Gasto anterior";
  private static final String FALLO_BAJA = "Fallo sintético antes de confirmar la baja histórica del sobre";

  @Autowired private UsuarioService usuarios;
  @Autowired private UsuarioRepository usuarioRepository;
  @Autowired private IngresoService ingresos;
  @Autowired private GastoService gastos;
  @Autowired private SobreService sobres;
  @Autowired private IngresoRecurrenteEjecucionService ejecucionesIngreso;
  @Autowired private GastoRecurrenteEjecucionService ejecucionesGasto;
  @Autowired private CicloRecurrenteUsuario ciclo;
  @Autowired private MovimientoPresupuestoService presupuesto;
  @Autowired private AsignacionMensualService asignaciones;
  @Autowired private IngresoRecurrenteEjecucionIntentoService intentoIngreso;
  @Autowired private GastoRecurrenteEjecucionIntentoService intentoGasto;
  @Autowired private NotificacionService notificaciones;
  @Autowired private JdbcClient jdbc;
  @Autowired private RelojPruebas reloj;
  @Autowired private MovimientoService movimientos;
  @Autowired private PlatformTransactionManager gestorTransacciones;
  @Autowired private EntityManager entityManager;
  @MockitoSpyBean private SobreRepository repositorioSobres;
  @MockitoSpyBean private GastoRepository repositorioGastos;
  @MockitoSpyBean private NotificacionRepository repositorioNotificaciones;

  private Long usuarioId;

  @BeforeEach
  void prepararUsuario() {
    // Los espías dan a esta clase su propio contexto y contenedor de pruebas.
    jdbc.sql("TRUNCATE TABLE usuarios RESTART IDENTITY CASCADE").update();
    usuarioId = usuarios.registrarUsuario(new RegistroUsuarioRequest("Recuperación histórica",
        "historico-" + UUID.randomUUID() + "@example.test", "contrasena-sintetica")).id();
    crearIngreso("Previsión futura", "1000", MAYO.plusMonths(2), true);
  }

  @Test
  void recuperaMasDeUnAnoSinDuplicadosConFechasProgramadasYUnaSolaAsignacionDelMesActual() {
    LocalDate inicio = LocalDate.of(2024, 12, 20);
    Long sobre = crearSobre("Histórico", "40");
    guardarMovimiento("INGRESO", "Fondos iniciales", "500", sobre, inicio, null, null);
    Long ingreso = crearIngreso("Ingreso mensual", "100", inicio, true);
    Long gasto = crearGasto("Gasto de fin de mes", "20", 31, sobre, inicio, true);
    var periodosIngreso = meses(LocalDate.of(2025, 1, 1), ABRIL);
    var periodosGasto = meses(LocalDate.of(2024, 12, 1), MARZO);
    assertThat(estado().obligacionesIngreso()).isEmpty();
    assertThat(estado().obligacionesGasto()).isEmpty();

    ejecutarCiclo(HOY);

    var recuperado = estado();
    assertThat(snapshots(recuperado.obligacionesIngreso())).containsExactlyElementsOf(
        snapshotsEsperados(periodosIngreso, 1, "Ingreso mensual", "100", null));
    assertThat(snapshots(recuperado.obligacionesGasto())).containsExactlyElementsOf(
        snapshotsEsperados(periodosGasto, 31, "Gasto de fin de mes", "20", sobre));
    var abonos = comprobarEjecuciones(recuperado, Tipo.INGRESO, ingreso, periodosIngreso.size(), HOY);
    var cargos = comprobarEjecuciones(recuperado, Tipo.GASTO, gasto, periodosGasto.size(), HOY);
    assertThat(recuperado.movimientos()).hasSize(1 + abonos.size() + cargos.size());
    assertThat(recuperado.avisos()).isEmpty();
    assertThat(recuperado.presupuestarios()).singleElement().satisfies(apunte -> assertThat(apunte)
        .containsEntry("tipo", "ASIGNACION").containsEntry("concepto", "Asignación mensual 2026-04")
        .containsEntry("importe", euros("40")).containsEntry("sobre_id", sobre).containsEntry("fecha", HOY));
    comprobarSaldos(recuperado, "1560", Map.of(sobre, euros("220")));

    ejecutarCiclo(HOY);

    assertThat(estado()).isEqualTo(recuperado);
    assertAll(
        () -> assertThat(abonos).as("fecha efectiva de cada abono histórico")
            .extracting(fila -> fila.get("fecha")).containsExactlyElementsOf(periodosIngreso),
        () -> assertThat(cargos).as("fecha efectiva de cada cargo histórico")
            .extracting(fila -> fila.get("fecha")).containsExactlyElementsOf(
                periodosGasto.stream().map(p -> p.withDayOfMonth(p.lengthOfMonth())).toList()));
  }

  @Test
  void editarUnIngresoMaterializaLoVencidoConElNombreYElImporteAnteriores() {
    Long ingreso = crearIngreso(NOMBRE_INGRESO, "100", INICIO, true);
    assertThat(ejecucionesIngreso.generarObligaciones(usuarioId, FEBRERO)).isOne();
    var antes = estado();

    enFecha(HOY, () -> ingresos.actualizarIngreso(usuarioId, ingreso,
        new ActualizarIngresoRequest("Ingreso actualizado", euros("140"), List.of())));

    var editado = estado();
    assertThat(configuracion(editado.ingresos(), ingreso))
        .containsEntry("nombre", "Ingreso actualizado").containsEntry("importe", euros("140"));
    assertThat(editado.obligacionesIngreso().getFirst()).isEqualTo(antes.obligacionesIngreso().getFirst());
    comprobarFinanzasIguales(antes, editado);
    ejecucionesIngreso.generarObligaciones(usuarioId, MAYO);
    var anteriores = snapshotsEsperados(VENCIDOS, 1, NOMBRE_INGRESO, "100", null);
    var esperadas = Stream.concat(anteriores.stream(),
        Stream.of(new Snapshot(MAYO, MAYO, "Ingreso actualizado", euros("140"), null))).toList();
    assertAll(
        () -> assertThat(snapshots(editado.obligacionesIngreso())).as("histórico al confirmar la edición")
            .containsExactlyElementsOf(anteriores),
        () -> assertThat(snapshots(estado().obligacionesIngreso())).as("histórico tras generar el periodo siguiente")
            .containsExactlyElementsOf(esperadas));
  }

  @Test
  void editarUnGastoMaterializaLoVencidoConElNombreImporteDiaYSobreAnteriores() {
    Long origen = crearSobre("Origen", "40");
    Long destino = crearSobre("Destino", "40");
    Long gasto = crearGasto(NOMBRE_GASTO, "20", 5, origen, INICIO, true);
    assertThat(ejecucionesGasto.generarObligaciones(usuarioId, FEBRERO.withDayOfMonth(5))).isOne();
    var antes = estado();

    enFecha(HOY, () -> gastos.actualizarGasto(usuarioId, gasto,
        new GastoRequest("Gasto actualizado", euros("30"), (short) 20, destino)));

    var editado = estado();
    assertThat(configuracion(editado.gastos(), gasto)).containsEntry("nombre", "Gasto actualizado")
        .containsEntry("importe", euros("30")).containsEntry("dia_mes", 20).containsEntry("sobre_id", destino);
    assertThat(editado.obligacionesGasto().getFirst()).isEqualTo(antes.obligacionesGasto().getFirst());
    comprobarFinanzasIguales(antes, editado);
    ejecucionesGasto.generarObligaciones(usuarioId, MAYO.withDayOfMonth(20));
    var anteriores = snapshotsEsperados(VENCIDOS, 5, NOMBRE_GASTO, "20", origen);
    var esperadas = Stream.concat(anteriores.stream(), Stream.of(
        new Snapshot(MAYO, MAYO.withDayOfMonth(20), "Gasto actualizado", euros("30"), destino))).toList();
    assertAll(
        () -> assertThat(snapshots(editado.obligacionesGasto())).as("histórico al confirmar la edición")
            .containsExactlyElementsOf(anteriores),
        () -> assertThat(snapshots(estado().obligacionesGasto())).as("histórico tras generar el periodo siguiente")
            .containsExactlyElementsOf(esperadas));
  }

  @Test
  void desactivarUnIngresoConservaLaObligacionPendienteYMaterializaLasVencidasAntesDeLaBaja() {
    Long ingreso = crearIngreso(NOMBRE_INGRESO, "100", INICIO, true);
    assertThat(ejecucionesIngreso.generarObligaciones(usuarioId, FEBRERO)).isOne();
    var antes = estado();

    enFecha(HOY, () -> ingresos.desactivarIngreso(usuarioId, ingreso, new DesactivarIngresoRequest(List.of())));

    var baja = estado();
    assertThat(configuracion(baja.ingresos(), ingreso)).containsEntry("activo", false);
    assertThat(baja.obligacionesIngreso().getFirst()).isEqualTo(antes.obligacionesIngreso().getFirst());
    assertThat(baja.obligacionesIngreso()).allSatisfy(fila -> assertThat(fila).containsEntry("estado", "PENDIENTE"));
    comprobarFinanzasIguales(antes, baja);

    ejecutarCiclo(MAYO);

    var despues = estado();
    assertThat(despues.obligacionesIngreso()).allSatisfy(fila -> assertThat(fila).containsEntry("estado", "EJECUTADO"));
    assertThat(despues.obligacionesIngreso()).noneSatisfy(fila -> assertThat(fila).containsEntry("periodo", MAYO));
    var esperadas = snapshotsEsperados(VENCIDOS, 1, NOMBRE_INGRESO, "100", null);
    assertAll(
        () -> assertThat(snapshots(baja.obligacionesIngreso())).as("pendientes al confirmar la baja")
            .containsExactlyElementsOf(esperadas),
        () -> assertThat(snapshots(despues.obligacionesIngreso())).as("ejecutadas tras la baja")
            .containsExactlyElementsOf(esperadas),
        () -> comprobarEjecuciones(despues, Tipo.INGRESO, ingreso, VENCIDOS.size(), MAYO),
        () -> comprobarSaldos(despues, "300", Map.of()));
  }

  @Test
  void desactivarUnGastoConservaLaObligacionPendienteYMaterializaLasVencidasAntesDeLaBaja() {
    Long sobre = crearSobre("Gastos históricos", "40");
    guardarMovimiento("INGRESO", "Fondos iniciales", "200", sobre, INICIO, null, null);
    Long gasto = crearGasto(NOMBRE_GASTO, "20", 5, sobre, INICIO, true);
    assertThat(ejecucionesGasto.generarObligaciones(usuarioId, FEBRERO.withDayOfMonth(5))).isOne();
    var antes = estado();

    enFecha(HOY, () -> gastos.desactivarGasto(usuarioId, gasto));

    var baja = estado();
    assertThat(configuracion(baja.gastos(), gasto)).containsEntry("activo", false);
    assertThat(baja.obligacionesGasto().getFirst()).isEqualTo(antes.obligacionesGasto().getFirst());
    assertThat(baja.obligacionesGasto()).allSatisfy(fila -> assertThat(fila).containsEntry("estado", "PENDIENTE"));
    comprobarFinanzasIguales(antes, baja);
    LocalDate despuesDeVencerMayo = MAYO.withDayOfMonth(6);

    ejecutarCiclo(despuesDeVencerMayo);

    var despues = estado();
    assertThat(despues.obligacionesGasto()).allSatisfy(fila -> assertThat(fila).containsEntry("estado", "EJECUTADO"));
    assertThat(despues.obligacionesGasto()).noneSatisfy(fila -> assertThat(fila).containsEntry("periodo", MAYO));
    var esperadas = snapshotsEsperados(VENCIDOS, 5, NOMBRE_GASTO, "20", sobre);
    assertAll(
        () -> assertThat(snapshots(baja.obligacionesGasto())).as("pendientes al confirmar la baja")
            .containsExactlyElementsOf(esperadas),
        () -> assertThat(snapshots(despues.obligacionesGasto())).as("ejecutadas tras la baja")
            .containsExactlyElementsOf(esperadas),
        () -> comprobarEjecuciones(despues, Tipo.GASTO, gasto, VENCIDOS.size(), despuesDeVencerMayo),
        () -> comprobarSaldos(despues, "0", Map.of(sobre, euros("140"))));
  }

  @Test
  void darDeBajaUnSobreMaterializaYCancelaLosGastosVencidosAntesDeDevolverElSaldo() {
    var datos = prepararBajaDeSobre();
    var antes = estado();

    enFecha(HOY, () -> sobres.desactivarSobre(usuarioId, datos.sobre()));

    var baja = estado();
    comprobarBajaDeSobre(datos, antes, baja);

    ejecutarCiclo(MAYO.withDayOfMonth(6));

    assertThat(estado()).isEqualTo(baja);
    assertThat(snapshots(baja.obligacionesGasto())).containsExactlyElementsOf(
        snapshotsEsperados(VENCIDOS, 5, NOMBRE_GASTO, "20", datos.sobre()));
  }

  @Test
  void darDeBajaElSobreOriginalCancelaPorSnapshotAunqueElGastoSeHayaTrasladado() {
    Long origen = crearSobre("Sobre original", "40");
    Long destino = crearSobre("Sobre actual", "40");
    Long gasto = crearGasto(NOMBRE_GASTO, "20", 5, origen, INICIO, true);
    LocalDate primerVencimiento = FEBRERO.withDayOfMonth(5);
    assertThat(ejecucionesGasto.generarObligaciones(usuarioId, primerVencimiento)).isOne();
    enFecha(primerVencimiento.plusDays(1), () -> gastos.actualizarGasto(usuarioId, gasto,
        new GastoRequest("Gasto trasladado", euros("25"), (short) 5, destino)));
    var antes = estado();

    enFecha(HOY, () -> sobres.desactivarSobre(usuarioId, origen));

    var despues = estado();
    assertThat(configuracion(despues.gastos(), gasto)).isEqualTo(configuracion(antes.gastos(), gasto))
        .containsEntry("activo", true).containsEntry("sobre_id", destino);
    assertThat(configuracion(despues.sobres(), origen)).containsEntry("activo", false);
    assertThat(configuracion(despues.sobres(), destino)).isEqualTo(configuracion(antes.sobres(), destino));
    assertThat(snapshots(despues.obligacionesGasto())).containsExactly(
        new Snapshot(FEBRERO, primerVencimiento, NOMBRE_GASTO, euros("20"), origen));
    assertThat(despues.obligacionesGasto()).singleElement().satisfies(fila -> {
      assertThat(fila).containsEntry("id", antes.obligacionesGasto().getFirst().get("id"));
      comprobarCancelada(fila);
    });
    comprobarFinanzasIguales(antes, despues);
  }

  @Test
  void unFalloTardioEnLaBajaRevierteGeneracionCancelacionDevolucionYDesactivacion() {
    var datos = prepararBajaDeSobre();
    var antes = estado();
    var durante = new AtomicReference<Estado>();
    var terminacion = new AtomicInteger(-1);
    doAnswer(invocacion -> {
      entityManager.flush();
      durante.set(estado());
      TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
        @Override
        public void afterCompletion(int resultado) {
          terminacion.set(resultado);
        }
      });
      throw new IllegalStateException(FALLO_BAJA);
    }).when(repositorioSobres).save(argThat((Sobre sobre) ->
        sobre != null && datos.sobre().equals(sobre.getId()) && !sobre.isActivo()));

    assertThatThrownBy(() -> enFecha(HOY, () -> sobres.desactivarSobre(usuarioId, datos.sobre())))
        .isInstanceOf(RuntimeException.class).hasMessageContaining(FALLO_BAJA);

    assertThat(terminacion.get()).isEqualTo(TransactionSynchronization.STATUS_ROLLED_BACK);
    assertThat(estado()).isEqualTo(antes);
    assertThat(durante.get()).isNotNull();
    comprobarBajaDeSobre(datos, antes, durante.get());
    assertThat(snapshots(durante.get().obligacionesGasto())).as("snapshots generados antes del fallo técnico")
        .containsExactlyElementsOf(snapshotsEsperados(VENCIDOS, 5, NOMBRE_GASTO, "20", datos.sobre()));
  }

  @Test
  void unaEjecucionV9ConApunteVinculadoConservaSuEvidenciaYNoSeEjecutaDeNuevo() {
    Long original = crearSobre("Sobre del apunte", "40");
    Long actual = crearSobre("Sobre de la configuración", "40");
    guardarMovimiento("INGRESO", "Fondos iniciales", "200", original, INICIO, null, null);
    Long gasto = crearGasto("Configuración posterior", "80", 5, actual, INICIO, false);
    Long movimiento = guardarMovimiento("GASTO", "Cargo histórico", "35", original, FEBRERO.withDayOfMonth(5),
        gasto, FEBRERO);
    Long obligacion = guardarObligacionHistorica(Tipo.GASTO, gasto, movimiento);
    var antes = estado();
    assertThat(snapshots(antes.obligacionesGasto())).containsExactly(
        new Snapshot(FEBRERO, FEBRERO.withDayOfMonth(5), null, null, null));
    assertThat(configuracion(antes.movimientos(), movimiento)).containsEntry("gasto_recurrente_id", gasto)
        .containsEntry("periodo_recurrente", FEBRERO).containsEntry("concepto", "Cargo histórico")
        .containsEntry("importe", euros("35")).containsEntry("sobre_id", original);

    recuperarAlArrancar();

    var despues = estado();
    comprobarFinanzasIguales(antes, despues);
    assertThat(despues.gastos()).isEqualTo(antes.gastos());
    assertThat(despues.obligacionesGasto()).singleElement().satisfies(fila -> {
      assertThat(fila).containsEntry("id", obligacion).containsEntry("estado", "EJECUTADO")
          .containsEntry("movimiento_id", movimiento);
      var datosEjecucion = new LinkedHashMap<>(fila);
      var datosAnteriores = new LinkedHashMap<>(antes.obligacionesGasto().getFirst());
      for (String campo : List.of("nombre", "importe", "sobre_id")) {
        datosEjecucion.remove(campo);
        datosAnteriores.remove(campo);
      }
      assertThat(datosEjecucion).isEqualTo(datosAnteriores);
      // Si se recuperan campos, la evidencia del fixture es el movimiento vinculado.
      assertThat(fila.get("nombre")).isIn(null, "Cargo histórico");
      assertThat(fila.get("importe")).isIn(null, euros("35"));
      assertThat(fila.get("sobre_id")).isIn(null, original);
    });
  }

  @ParameterizedTest
  @EnumSource(Tipo.class)
  void unSnapshotPendienteNoVerificableNoGeneraApuntesNiSeReintentaIndefinidamente(Tipo tipo) {
    Long config;
    if (tipo == Tipo.GASTO) {
      Long sobre = crearSobre("Sobre de la configuración actual", "40");
      guardarMovimiento("INGRESO", "Fondos iniciales", "200", sobre, INICIO, null, null);
      config = crearGasto("Gasto actual", "20", 5, sobre, INICIO, false);
    } else {
      config = crearIngreso("Ingreso actual", "100", INICIO, false);
    }
    Long obligacion = guardarObligacionHistorica(tipo, config, null);
    var antes = estado();
    var fila = configuracion(antes.obligaciones(tipo), obligacion);
    assertThat(fila).containsEntry("nombre", null).containsEntry("importe", null).containsEntry("movimiento_id", null);
    if (tipo == Tipo.GASTO) {
      assertThat(fila).containsEntry("sobre_id", null);
    }

    recuperarAlArrancar();

    var detectado = estado();
    comprobarSinApuntesNuevos(antes, detectado);
    assertThat(detectado.intentos(tipo)).containsAll(antes.intentos(tipo));
    assertThat(configuracion(detectado.obligaciones(tipo), obligacion)).containsEntry("movimiento_id", null);

    recuperarAlArrancar();

    var repetido = estado();
    comprobarSinApuntesNuevos(antes, repetido);
    assertAll(
        () -> assertThat(repetido.intentos(tipo)).as("intentos conservados tras detectar el snapshot sin evidencia")
            .isEqualTo(detectado.intentos(tipo)),
        () -> assertThat(repetido.avisos()).as("avisos tras repetir el mismo ciclo").isEqualTo(detectado.avisos()),
        () -> assertThat(repetido.obligaciones(tipo)).isEqualTo(detectado.obligaciones(tipo)));
  }

  @Test
  void cambiarElDiaVariasVecesNoReabreVencimientosYaPasados() {
    Long sobre = crearSobre("Calendario", "40");
    Long gasto = crearGasto("Calendario original", "20", 20, sobre, INICIO, true);

    enFecha(INICIO.plusDays(3), () -> gastos.actualizarGasto(usuarioId, gasto,
        new GastoRequest("Cambio de enero", euros("21"), (short) 5, sobre)));
    enFecha(FEBRERO.plusDays(2), () -> gastos.actualizarGasto(usuarioId, gasto,
        new GastoRequest("Cambio de febrero", euros("22"), (short) 1, sobre)));
    assertThat(ejecucionesGasto.generarObligaciones(usuarioId, FEBRERO.withDayOfMonth(28))).isZero();

    enFecha(MARZO.withDayOfMonth(10), () -> gastos.actualizarGasto(usuarioId, gasto,
        new GastoRequest("Cambio de marzo", euros("23"), (short) 20, sobre)));
    ejecucionesGasto.generarObligaciones(usuarioId, ABRIL.withDayOfMonth(20));

    assertThat(snapshots(estado().obligacionesGasto())).containsExactly(
        new Snapshot(MARZO, MARZO, "Cambio de febrero", euros("22"), sobre),
        new Snapshot(ABRIL, ABRIL.withDayOfMonth(20), "Cambio de marzo", euros("23"), sobre));
  }

  @Test
  void unFalloAlEditarElGastoRevierteElSnapshotYElCambioDeConfiguracion() {
    Long sobre = crearSobre("Rollback de edición", "40");
    Long gasto = crearGasto(NOMBRE_GASTO, "20", 5, sobre, INICIO, true);
    var antes = estado();
    var durante = new AtomicReference<Estado>();
    String fallo = "Fallo sintético al confirmar la edición";
    doAnswer(invocacion -> {
      entityManager.flush();
      durante.set(estado());
      throw new IllegalStateException(fallo);
    }).when(repositorioGastos).save(argThat((GastoRecurrente configuracion) ->
        configuracion != null && gasto.equals(configuracion.getId()) && "Edición fallida".equals(configuracion.getNombre())));

    assertThatThrownBy(() -> enFecha(HOY, () -> gastos.actualizarGasto(usuarioId, gasto,
        new GastoRequest("Edición fallida", euros("30"), (short) 20, sobre))))
        .isInstanceOf(RuntimeException.class).hasMessageContaining(fallo);

    assertThat(configuracion(durante.get().gastos(), gasto)).containsEntry("nombre", "Edición fallida");
    assertThat(snapshots(durante.get().obligacionesGasto()))
        .containsExactlyElementsOf(snapshotsEsperados(VENCIDOS, 5, NOMBRE_GASTO, "20", sobre));
    assertThat(estado()).isEqualTo(antes);
  }

  @Test
  void elCicloEnEsperaVeLaEdicionYSusSnapshotsConfirmadosJuntos() throws Exception {
    Long sobre = crearSobre("Concurrencia", "40");
    Long gasto = crearGasto(NOMBRE_GASTO, "20", 5, sobre, INICIO, true);
    guardarMovimiento("INGRESO", "Fondos iniciales", "200", sobre, INICIO, null, null);
    var antes = estado();
    var edicionEscrita = new CompletableFuture<Integer>();
    var confirmar = new CountDownLatch(1);
    doAnswer(invocacion -> {
      var guardado = repositorioGastos.saveAndFlush(invocacion.getArgument(0));
      assertThat(snapshots(estado().obligacionesGasto()))
          .containsExactlyElementsOf(snapshotsEsperados(VENCIDOS, 5, NOMBRE_GASTO, "20", sobre));
      edicionEscrita.complete(jdbc.sql("SELECT pg_backend_pid()").query(Integer.class).single());
      assertThat(confirmar.await(24, SECONDS)).isTrue();
      return guardado;
    }).when(repositorioGastos).save(argThat((GastoRecurrente configuracion) ->
        configuracion != null && gasto.equals(configuracion.getId()) && "Edición concurrente".equals(configuracion.getNombre())));

    try (var ejecutor = new EjecutorConcurrente()) {
      var edicion = ejecutor.submit(() -> {
        try {
          enFecha(HOY, () -> gastos.actualizarGasto(usuarioId, gasto,
              new GastoRequest("Edición concurrente", euros("30"), (short) 20, sobre)));
        } catch (RuntimeException | Error problema) {
          edicionEscrita.completeExceptionally(problema);
          throw problema;
        }
        return null;
      });
      try {
        int pid = edicionEscrita.get(12, SECONDS);
        var cicloEnEspera = ejecutor.submit(() -> {
          ejecutarCiclo(HOY);
          return null;
        });
        await().pollInSameThread().atMost(Duration.ofSeconds(12)).until(() -> {
          assertThat(cicloEnEspera.isDone()).isFalse();
          return jdbc.sql("""
              SELECT EXISTS (SELECT 1 FROM pg_stat_activity
              WHERE datname = current_database() AND :pid = ANY(pg_blocking_pids(pid)))
              """).param("pid", pid).query(Boolean.class).single();
        });
        assertThat(estado()).isEqualTo(antes);
        confirmar.countDown();
        edicion.get(12, SECONDS);
        cicloEnEspera.get(12, SECONDS);
      } finally {
        confirmar.countDown();
      }
    }
    var despues = estado();
    assertThat(configuracion(despues.gastos(), gasto)).containsEntry("nombre", "Edición concurrente");
    assertThat(snapshots(despues.obligacionesGasto()))
        .containsExactlyElementsOf(snapshotsEsperados(VENCIDOS, 5, NOMBRE_GASTO, "20", sobre));
    comprobarEjecuciones(despues, Tipo.GASTO, gasto, VENCIDOS.size(), HOY);
    comprobarSaldos(despues, "0", Map.of(sobre, euros("140")));
  }

  @Test
  void losIntentosDirectosClasificanSnapshotsIncompletosYElCicloEjecutaLosValidos() {
    Long sobre = crearSobre("Revisión y recurrencia", "40");
    Long ingresoAntiguo = crearIngreso("Ingreso incompleto", "100", INICIO, false);
    Long gastoAntiguo = crearGasto("Gasto incompleto", "20", 5, sobre, INICIO, false);
    Long revisionIngreso = guardarObligacionHistorica(Tipo.INGRESO, ingresoAntiguo, null);
    Long revisionGasto = guardarObligacionHistorica(Tipo.GASTO, gastoAntiguo, null);
    Long ingresoValido = crearIngreso("Ingreso válido", "100", ABRIL, true);
    Long gastoValido = crearGasto("Gasto válido", "20", 5, sobre, ABRIL, true);
    var antes = estado();

    enFecha(HOY, () -> {
      assertThat(intentoIngreso.intentarEjecutar(revisionIngreso, HOY)).isFalse();
      assertThat(intentoGasto.intentarEjecutar(revisionGasto, HOY)).isFalse();
    });

    var clasificado = estado();
    comprobarSinApuntesNuevos(antes, clasificado);
    assertThat(clasificado.intentosIngreso()).isEqualTo(antes.intentosIngreso());
    assertThat(clasificado.intentosGasto()).isEqualTo(antes.intentosGasto());
    for (Tipo tipo : Tipo.values()) {
      assertThat(clasificado.obligaciones(tipo)).singleElement().satisfies(fila -> assertThat(fila)
          .containsEntry("estado", "PENDIENTE_REVISION").containsEntry("numero_intentos", 1)
          .containsEntry("movimiento_id", null));
    }
    assertThat(notificaciones.consultarNotificaciones(usuarioId)).hasSize(2).allSatisfy(aviso -> {
      assertThat(aviso.tipo()).isEqualTo(TipoNotificacion.OBLIGACION_RECURRENTE_REVISION);
      assertThat(aviso.intentoId()).isNull();
    });
    enFecha(HOY, () -> {
      assertThat(intentoIngreso.intentarEjecutar(revisionIngreso, HOY)).isFalse();
      assertThat(intentoGasto.intentarEjecutar(revisionGasto, HOY)).isFalse();
    });
    assertThat(estado()).isEqualTo(clasificado);

    ejecutarCiclo(HOY);

    var ejecutado = estado();
    assertThat(ejecutado.avisos()).isEqualTo(clasificado.avisos());
    assertThat(ejecutado.intentosIngreso()).hasSize(2);
    assertThat(ejecutado.intentosGasto()).hasSize(2);
    assertThat(ejecutado.obligacionesIngreso()).hasSize(2).first().isEqualTo(clasificado.obligacionesIngreso().getFirst());
    assertThat(ejecutado.obligacionesGasto()).hasSize(2).first().isEqualTo(clasificado.obligacionesGasto().getFirst());
    assertThat(ejecutado.obligacionesIngreso().getLast())
        .containsEntry("estado", "EJECUTADO").containsEntry("ingreso_recurrente_id", ingresoValido);
    assertThat(ejecutado.obligacionesGasto().getLast())
        .containsEntry("estado", "EJECUTADO").containsEntry("gasto_recurrente_id", gastoValido);
    recuperarAlArrancar();
    assertThat(estado()).isEqualTo(ejecutado);
  }

  @Test
  void laBajaCancelaLaRevisionSoloSiElSobreEstaAcreditado() {
    Long sobre = crearSobre("Baja con revisión", "40");
    Long configuracionConocida = crearGasto("Sobre conocido", "20", 5, sobre, INICIO, false);
    Long configuracionDesconocida = crearGasto("Sobre desconocido", "20", 5, sobre, INICIO, false);
    Long conocida = guardarObligacionHistorica(Tipo.GASTO, configuracionConocida, null);
    Long desconocida = guardarObligacionHistorica(Tipo.GASTO, configuracionDesconocida, null);
    jdbc.sql("UPDATE gastos_recurrentes_ejecuciones SET sobre_id = :sobre WHERE id = :id")
        .param("sobre", sobre).param("id", conocida).update();
    enFecha(HOY, () -> {
      assertThat(intentoGasto.intentarEjecutar(conocida, HOY)).isFalse();
      assertThat(intentoGasto.intentarEjecutar(desconocida, HOY)).isFalse();
    });
    var antes = estado();
    assertThat(antes.obligacionesGasto()).allSatisfy(fila -> assertThat(fila).containsEntry("estado", "PENDIENTE_REVISION"));

    enFecha(HOY, () -> sobres.desactivarSobre(usuarioId, sobre));

    var baja = estado();
    assertThat(configuracion(baja.sobres(), sobre)).containsEntry("activo", false);
    assertThat(configuracion(baja.obligacionesGasto(), conocida)).containsEntry("estado", "CANCELADO")
        .containsEntry("numero_intentos", 1).containsEntry("fecha_cancelacion", marcaProcesamiento(HOY));
    assertThat(configuracion(baja.obligacionesGasto(), desconocida))
        .isEqualTo(configuracion(antes.obligacionesGasto(), desconocida));
    comprobarFinanzasIguales(antes, baja);
  }

  @Test
  void laCoberturaDeUnGastoHistoricoNoSeCuentaComoAportacionDelMesActual() {
    Long sobre = crearSobre("Cobertura histórica", "30");
    Long gasto = crearGasto("Cargo de marzo", "80", 5, sobre, MARZO, true);
    assertThat(ejecucionesGasto.generarObligaciones(usuarioId, MARZO.withDayOfMonth(5))).isOne();
    // Una configuración antigua e inactiva sin fecha de baja acreditada conserva su obligación existente.
    jdbc.sql("UPDATE gastos_recurrentes SET activo = false WHERE id = :id").param("id", gasto).update();
    guardarMovimiento("INGRESO", "Fondos sin asignar", "100", null, INICIO, null, null);

    ejecutarCiclo(HOY);

    var recuperado = estado();
    assertThat(recuperado.obligacionesGasto()).singleElement().satisfies(fila -> {
      assertThat(fila).containsEntry("periodo", MARZO).containsEntry("estado", "EJECUTADO");
      assertThat(configuracion(recuperado.movimientos(), (Long) fila.get("movimiento_id")))
          .containsEntry("fecha", MARZO.withDayOfMonth(5)).containsEntry("importe", euros("80"));
    });
    assertThat(recuperado.presupuestarios()).hasSize(2).anySatisfy(fila ->
        assertThat(fila).containsEntry("concepto", "Cobertura automática de gasto").containsEntry("importe", euros("50"))
            .containsEntry("movimiento_id", recuperado.obligacionesGasto().getFirst().get("movimiento_id")));
    comprobarSaldos(recuperado, "20", Map.of(sobre, euros("0")));

    enFecha(HOY, () -> asignaciones.actualizarPresupuestoMensual(usuarioId, sobre, euros("70")));

    var ampliado = estado();
    assertThat(ampliado.movimientos()).isEqualTo(recuperado.movimientos());
    assertThat(ampliado.intentosGasto()).isEqualTo(recuperado.intentosGasto());
    assertThat(ampliado.presupuestarios()).hasSize(3).last().satisfies(fila -> assertThat(fila)
        .containsEntry("concepto", "Asignación mensual 2026-04").containsEntry("importe", euros("20"))
        .containsEntry("fecha", HOY));
    comprobarSaldos(ampliado, "0", Map.of(sobre, euros("20")));
  }

  @ParameterizedTest
  @EnumSource(value = Discrepancia.class, names = {"TITULAR", "TIPO"}, mode = EnumSource.Mode.EXCLUDE)
  void conciliaSoloUnApunteAcreditado(Discrepancia discrepancia) {
    assertAll(
        () -> comprobarConciliacion(Tipo.INGRESO, discrepancia),
        () -> comprobarConciliacion(Tipo.GASTO, discrepancia));
  }

  private void comprobarConciliacion(Tipo tipo, Discrepancia discrepancia) {
    Long sobre = tipo == Tipo.GASTO ? crearSobre("Sobre del snapshot", "40") : null;
    Long otroUsuario = discrepancia == Discrepancia.TITULAR
        ? usuarios.registrarUsuario(new RegistroUsuarioRequest("Otro titular",
            UUID.randomUUID() + "@example.test", "contrasena-sintetica")).id() : usuarioId;
    Long sobreApunte = discrepancia == Discrepancia.SOBRE ? crearSobre("Sobre contradictorio", "40") : sobre;
    Long config = crearConfiguracion(tipo, sobre, INICIO);
    LocalDate programada = tipo == Tipo.GASTO ? FEBRERO.withDayOfMonth(5) : FEBRERO;
    Long obligacion = crearPendiente(tipo, config, sobre, programada);
    String tipoApunte = discrepancia == Discrepancia.TIPO
        ? (tipo == Tipo.GASTO ? "INGRESO" : "GASTO") : tipo.name();
    Long movimiento = crearApunte(tipo, config, otroUsuario, tipoApunte, sobreApunte,
        discrepancia == Discrepancia.IMPORTE ? "19" : "20",
        discrepancia == Discrepancia.CONCEPTO ? "Otro concepto" : "Snapshot",
        discrepancia == Discrepancia.FECHA ? programada.minusDays(1) : programada.plusDays(1));
    var antes = estado();
    var apunteAnterior = leerApunte(movimiento);
    boolean compatible = discrepancia == Discrepancia.NINGUNA;

    enFecha(HOY, () -> assertThat(ejecutarIntento(tipo, obligacion)).isEqualTo(compatible));

    var despues = estado();
    assertThat(leerApunte(movimiento)).isEqualTo(apunteAnterior);
    comprobarSinApuntesNuevos(antes, despues);
    assertThat(configuracion(despues.obligaciones(tipo), obligacion))
        .containsEntry("estado", compatible ? "EJECUTADO" : "PENDIENTE_REVISION")
        .containsEntry("movimiento_id", compatible ? movimiento : null)
        .containsEntry("numero_intentos", compatible ? 1 : 0);
    assertThat(despues.intentos(tipo)).hasSize(antes.intentos(tipo).size() + (compatible ? 1 : 0));
    assertThat(despues.avisos()).hasSize(antes.avisos().size() + (compatible ? 0 : 1));
    enFecha(HOY, () -> assertThat(ejecutarIntento(tipo, obligacion)).isFalse());
    assertThat(estado()).isEqualTo(despues);
  }

  @ParameterizedTest
  @EnumSource(Tipo.class)
  void unaObligacionCompletaAnteriorAlAltaPasaARevision(Tipo tipo) {
    Long sobre = tipo == Tipo.GASTO ? crearSobre("Gasto anterior al alta", "40") : null;
    if (sobre != null) {
      guardarMovimiento("INGRESO", "Fondos iniciales", "100", sobre, INICIO, null, null);
    }
    Long config = crearConfiguracion(tipo, sobre, FEBRERO.withDayOfMonth(10));
    Long id = crearPendiente(tipo, config, sobre, FEBRERO.withDayOfMonth(5));
    var antes = estado();

    enFecha(HOY, () -> assertThat(ejecutarIntento(tipo, id)).isFalse());

    var despues = estado();
    comprobarSinApuntesNuevos(antes, despues);
    assertThat(configuracion(despues.obligaciones(tipo), id)).containsEntry("estado", "PENDIENTE_REVISION");
    assertThat(despues.intentos(tipo)).isEqualTo(antes.intentos(tipo));
    assertThat(despues.avisos()).hasSize(1);
  }

  @Test
  void laBajaNoCancelaUnaRevisionSiHayEvidenciaContradictoriaSobreElSobre() {
    Long informado = crearSobre("Sobre informado", "40");
    Long acreditadoPorApunte = crearSobre("Sobre del movimiento", "40");
    Long config = crearConfiguracion(Tipo.GASTO, informado, INICIO);
    Long id = crearPendiente(Tipo.GASTO, config, informado, FEBRERO.withDayOfMonth(5));
    Long movimiento = crearApunte(Tipo.GASTO, config, usuarioId, "GASTO", acreditadoPorApunte,
        "20", "Snapshot", FEBRERO.withDayOfMonth(5));
    jdbc.sql("UPDATE gastos_recurrentes_ejecuciones SET movimiento_id = :mov, estado = 'PENDIENTE_REVISION' WHERE id = :id")
        .param("mov", movimiento).param("id", id).update();
    var antes = estado();

    enFecha(HOY, () -> sobres.desactivarSobre(usuarioId, informado));

    var baja = estado();
    assertThat(configuracion(baja.sobres(), informado)).containsEntry("activo", false);
    assertThat(baja.obligacionesGasto()).isEqualTo(antes.obligacionesGasto());
    comprobarFinanzasIguales(antes, baja);
  }

  @ParameterizedTest
  @ValueSource(strings = {"PENDIENTE_REVISION", "CANCELADO", "EJECUTADO"})
  void elEscritorDirectoRespetaElEstadoPersistido(String estadoObligacion) {
    Long sobre = crearSobre("Fondos para probar escritura directa", "40");
    guardarMovimiento("INGRESO", "Fondos iniciales", "100", sobre, INICIO, null, null);
    Long gasto = crearConfiguracion(Tipo.GASTO, sobre, INICIO);
    Long id = crearPendiente(Tipo.GASTO, gasto, sobre, FEBRERO.withDayOfMonth(5));
    jdbc.sql("UPDATE gastos_recurrentes_ejecuciones SET estado = :estado WHERE id = :id")
        .param("estado", estadoObligacion).param("id", id).update();
    var antes = estado();
    var tx = new TransactionTemplate(gestorTransacciones);

    enFecha(HOY, () -> tx.executeWithoutResult(transaccion -> {
      var instancia = entityManager.find(GastoRecurrenteEjecucion.class, id);
      // La instancia manipulada no debe prevalecer sobre el estado persistido.
      entityManager.detach(instancia);
      instancia.setEstado(com.example.demo.gasto.EstadoGastoRecurrenteEjecucion.PENDIENTE);
      assertThat(movimientos.registrarEjecucionGastoRecurrente(instancia)).isFalse();
    }));

    assertThat(estado()).isEqualTo(antes);
  }

  @ParameterizedTest
  @ValueSource(strings = {"PENDIENTE_REVISION", "EJECUTADO"})
  void elEscritorDirectoDeIngresosRespetaElEstadoPersistido(String estadoObligacion) {
    Long ingreso = crearConfiguracion(Tipo.INGRESO, null, INICIO);
    Long id = crearPendiente(Tipo.INGRESO, ingreso, null, FEBRERO);
    jdbc.sql("UPDATE ingresos_recurrentes_ejecuciones SET estado = :estado WHERE id = :id")
        .param("estado", estadoObligacion).param("id", id).update();
    var antes = estado();
    var tx = new TransactionTemplate(gestorTransacciones);

    enFecha(HOY, () -> tx.executeWithoutResult(transaccion -> {
      var instancia = entityManager.find(IngresoRecurrenteEjecucion.class, id);
      assertThat(movimientos.registrarEjecucionIngresoRecurrente(instancia)).isFalse();
    }));

    assertThat(estado()).isEqualTo(antes);
  }

  @Test
  void alFallarElAvisoDeRevisionLaObligacionSiguePendienteSinOtroIntento() {
    Long ingreso = crearConfiguracion(Tipo.INGRESO, null, INICIO);
    Long id = guardarObligacionHistorica(Tipo.INGRESO, ingreso, null);
    var antes = estado();
    String fallo = "Fallo sintético al guardar el aviso de revisión";
    doAnswer(invocacion -> {
      entityManager.flush();
      assertThat(jdbc.sql("SELECT estado FROM ingresos_recurrentes_ejecuciones WHERE id = :id")
          .param("id", id).query(String.class).single()).isEqualTo("PENDIENTE_REVISION");
      throw new IllegalStateException(fallo);
    }).when(repositorioNotificaciones).save(argThat((Notificacion aviso) ->
        aviso != null && aviso.getTipo() == TipoNotificacion.OBLIGACION_RECURRENTE_REVISION));

    assertThatThrownBy(() -> enFecha(HOY, () -> ejecutarIntento(Tipo.INGRESO, id))).hasMessageContaining(fallo);

    assertThat(estado()).isEqualTo(antes);
  }

  @Test
  void dosCambiosElMismoDiaConservanElVencimientoDeFinDeMesYElDiaUnoSiguiente() {
    Long sobre = crearSobre("Calendario de fin de mes", "40");
    Long gasto = crearGasto(NOMBRE_GASTO, "20", 31, sobre, ABRIL, true);
    LocalDate finDeAbril = ABRIL.withDayOfMonth(30);
    enFecha(finDeAbril, () -> {
      gastos.actualizarGasto(usuarioId, gasto, new GastoRequest("Primer cambio", euros("21"), (short) 1, sobre));
      gastos.actualizarGasto(usuarioId, gasto, new GastoRequest("Segundo cambio", euros("22"), (short) 1, sobre));
    });
    enFecha(MAYO, () -> gastos.actualizarGasto(usuarioId, gasto,
        new GastoRequest("Calendario de junio", euros("23"), (short) 31, sobre)));
    ejecucionesGasto.generarObligaciones(usuarioId, MAYO.plusMonths(1).withDayOfMonth(30));

    assertThat(snapshots(estado().obligacionesGasto())).containsExactly(
        new Snapshot(ABRIL, finDeAbril, NOMBRE_GASTO, euros("20"), sobre),
        new Snapshot(MAYO, MAYO, "Segundo cambio", euros("22"), sobre),
        new Snapshot(MAYO.plusMonths(1), MAYO.plusMonths(1).withDayOfMonth(30), "Calendario de junio", euros("23"), sobre));
  }

  private boolean ejecutarIntento(Tipo tipo, Long id) {
    return tipo == Tipo.GASTO ? intentoGasto.intentarEjecutar(id, HOY) : intentoIngreso.intentarEjecutar(id, HOY);
  }

  @Test
  void elCicloRecuperaSinHuecosLosVencimientosAcreditadosDesdeElCorteLegado() {
    Long sobre = crearSobre("Calendario migrado", "40");
    Long ingreso = crearIngreso("Ingreso acreditado desde el corte", "100", INICIO, true);
    Long gasto = crearGasto("Gasto acreditado desde el corte", "20", 1, sobre, INICIO, true);
    jdbc.sql("UPDATE ingresos_recurrentes SET origen_vigencia = 'LEGADA', vencimientos_desde = :corte WHERE id = :id")
        .param("corte", MAYO).param("id", ingreso).update();
    jdbc.sql("UPDATE gastos_recurrentes SET origen_vigencia = 'LEGADA', vencimientos_desde = :corte WHERE id = :id")
        .param("corte", MAYO).param("id", gasto).update();

    ejecutarCiclo(HOY);

    assertThat(estado().obligacionesIngreso()).isEmpty();
    assertThat(estado().obligacionesGasto()).isEmpty();
    ejecutarCiclo(MAYO.plusMonths(1));
    var despues = estado();
    assertThat(snapshots(despues.obligacionesIngreso())).containsExactlyElementsOf(
        snapshotsEsperados(List.of(MAYO, MAYO.plusMonths(1)), 1, "Ingreso acreditado desde el corte", "100", null));
    assertThat(snapshots(despues.obligacionesGasto())).containsExactlyElementsOf(
        snapshotsEsperados(List.of(MAYO, MAYO.plusMonths(1)), 1, "Gasto acreditado desde el corte", "20", sobre));
    comprobarEjecuciones(despues, Tipo.INGRESO, ingreso, 2, MAYO.plusMonths(1));
    comprobarEjecuciones(despues, Tipo.GASTO, gasto, 2, MAYO.plusMonths(1));
    ejecutarCiclo(MAYO.plusMonths(1));
    assertThat(estado()).isEqualTo(despues);
  }

  private Long crearConfiguracion(Tipo tipo, Long sobre, LocalDate inicio) {
    return tipo == Tipo.GASTO ? crearGasto("Configuración", "20", 5, sobre, inicio, false)
        : crearIngreso("Configuración", "20", inicio, false);
  }

  private Long crearPendiente(Tipo tipo, Long config, Long sobre, LocalDate programada) {
    String columnasSobre = tipo == Tipo.GASTO ? ", sobre_id" : "";
    String valorSobre = tipo == Tipo.GASTO ? ", :sobre" : "";
    var consulta = jdbc.sql("""
        INSERT INTO %s_recurrentes_ejecuciones (%s_recurrente_id, periodo, fecha_programada, nombre, importe%s)
        VALUES (:config, :periodo, :programada, 'Snapshot', 20%s) RETURNING id
        """.formatted(tipo.tabla, tipo.origen, columnasSobre, valorSobre))
        .param("config", config).param("periodo", FEBRERO).param("programada", programada);
    if (tipo == Tipo.GASTO) {
      consulta = consulta.param("sobre", sobre);
    }
    return consulta.query(Long.class).single();
  }

  private Long crearApunte(Tipo tipo, Long config, Long titular, String tipoApunte, Long sobre, String importe,
      String concepto, LocalDate fecha) {
    return jdbc.sql("""
        INSERT INTO movimientos (usuario_id, sobre_id, tipo, concepto, importe, fecha,
            %s_recurrente_id, periodo_recurrente)
        VALUES (:titular, :sobre, :tipo, :concepto, :importe, :fecha, :config, :periodo) RETURNING id
        """.formatted(tipo.origen)).param("titular", titular).param("sobre", sobre).param("tipo", tipoApunte)
        .param("concepto", concepto).param("importe", euros(importe)).param("fecha", fecha)
        .param("config", config).param("periodo", FEBRERO).query(Long.class).single();
  }

  private Map<String, Object> leerApunte(Long id) {
    return jdbc.sql("SELECT * FROM movimientos WHERE id = :id").param("id", id).query().singleRow();
  }

  enum Discrepancia {
    NINGUNA, TITULAR, TIPO, IMPORTE, CONCEPTO, SOBRE, FECHA
  }

  private BajaSobre prepararBajaDeSobre() {
    Long sobre = crearSobre("Sobre a desactivar", "40");
    guardarMovimiento("INGRESO", "Fondos iniciales", "70", sobre, INICIO, null, null);
    Long gasto = crearGasto(NOMBRE_GASTO, "20", 5, sobre, INICIO, true);
    assertThat(ejecucionesGasto.generarObligaciones(usuarioId, FEBRERO.withDayOfMonth(5))).isOne();
    return new BajaSobre(sobre, gasto);
  }

  private static void comprobarBajaDeSobre(BajaSobre datos, Estado antes, Estado baja) {
    assertThat(configuracion(baja.sobres(), datos.sobre())).containsEntry("activo", false);
    assertThat(configuracion(baja.gastos(), datos.gasto())).containsEntry("activo", false);
    assertThat(baja.obligacionesGasto().getFirst()).containsEntry("id", antes.obligacionesGasto().getFirst().get("id"));
    assertThat(baja.obligacionesGasto()).allSatisfy(RecuperacionHistoricaTests::comprobarCancelada);
    assertThat(baja.movimientos()).isEqualTo(antes.movimientos());
    assertThat(baja.intentosGasto()).isEqualTo(antes.intentosGasto());
    assertThat(baja.avisos()).isEqualTo(antes.avisos());
    assertThat(baja.presupuestarios()).singleElement().satisfies(fila -> assertThat(fila)
        .containsEntry("tipo", "RETIRADA").containsEntry("sobre_id", datos.sobre())
        .containsEntry("importe", euros("-70")));
    comprobarSaldos(baja, "70", Map.of(datos.sobre(), euros("0")));
  }

  private static void comprobarCancelada(Map<String, Object> fila) {
    assertThat(fila).containsEntry("estado", "CANCELADO").containsEntry("numero_intentos", 0)
        .containsEntry("fecha_cancelacion", marcaProcesamiento(HOY)).containsEntry("movimiento_id", null);
  }

  private static List<Map<String, Object>> comprobarEjecuciones(Estado estado, Tipo tipo, Long recurrenteId,
      int cantidad, LocalDate procesamiento) {
    var intentos = estado.intentos(tipo);
    assertThat(intentos).hasSize(cantidad).allSatisfy(fila -> assertThat(fila)
        .containsEntry("resultado", "EJECUTADO").containsEntry("fecha_intento", marcaProcesamiento(procesamiento))
        .containsEntry("error", null));
    var movimientos = estado.movimientos().stream()
        .filter(fila -> recurrenteId.equals(fila.get(tipo.origen + "_recurrente_id")))
        .sorted(Comparator.comparing(fila -> (LocalDate) fila.get("periodo_recurrente"))).toList();
    assertThat(movimientos).hasSize(cantidad);
    assertThat(estado.obligaciones(tipo)).hasSize(cantidad).allSatisfy(fila -> {
      assertThat(fila).containsEntry("estado", "EJECUTADO").containsEntry("numero_intentos", 1)
          .containsEntry("fecha_ejecucion", marcaProcesamiento(procesamiento))
          .containsEntry("fecha_ultimo_intento", marcaProcesamiento(procesamiento)).containsEntry("ultimo_error", null);
      assertThat(intentos).filteredOn(intento -> intento.get("ejecucion_id").equals(fila.get("id"))).hasSize(1);
      assertThat(movimientos).filteredOn(mov -> mov.get("id").equals(fila.get("movimiento_id"))).singleElement()
          .satisfies(mov -> assertThat(mov).containsEntry("periodo_recurrente", fila.get("periodo"))
              .containsEntry("tipo", tipo.name()).containsEntry("concepto", fila.get("nombre"))
              .containsEntry("importe", fila.get("importe")).containsEntry("sobre_id", fila.get("sobre_id")));
    });
    return movimientos;
  }

  private void ejecutarCiclo(LocalDate fecha) {
    enFecha(fecha, () -> assertThat(ciclo.procesar(usuarioId)).isTrue());
  }

  private void recuperarAlArrancar() {
    var orquestador = new EjecucionRecurrentesOrquestador(ciclo, usuarioRepository);
    enFecha(HOY, orquestador::recuperarObligacionesAlArrancar);
  }

  private static Instant marcaProcesamiento(LocalDate fecha) {
    return RelojPruebas.marcaMadrid(fecha.atTime(12, 30)).toInstant();
  }

  private void enFecha(LocalDate fecha, Runnable operacion) {
    try (var alcance = reloj.fijar(marcaProcesamiento(fecha))) {
      operacion.run();
    }
  }

  private Long crearSobre(String nombre, String mensual) {
    return jdbc.sql("""
        INSERT INTO sobres (usuario_id, nombre, presupuesto_mensual, prioridad, activo)
        VALUES (:usuario, :nombre, :mensual, 1, true) RETURNING id
        """).param("usuario", usuarioId).param("nombre", nombre).param("mensual", euros(mensual))
        .query(Long.class).single();
  }

  private Long crearIngreso(String nombre, String importe, LocalDate creacion, boolean activo) {
    return jdbc.sql("""
        INSERT INTO ingresos_recurrentes (usuario_id, nombre, importe, dia_mes, activo, fecha_creacion, fecha_alta_negocio)
        VALUES (:usuario, :nombre, :importe, 1, :activo, CAST(:fecha AS timestamp) AT TIME ZONE 'Europe/Madrid', CAST(:fecha AS date)) RETURNING id
        """).param("usuario", usuarioId).param("nombre", nombre).param("importe", euros(importe))
        .param("fecha", creacion.atStartOfDay()).param("activo", activo).query(Long.class).single();
  }

  private Long crearGasto(String nombre, String importe, int dia, Long sobre, LocalDate creacion, boolean activo) {
    return jdbc.sql("""
        INSERT INTO gastos_recurrentes (usuario_id, sobre_id, nombre, importe, dia_mes, activo, fecha_creacion, fecha_alta_negocio)
        VALUES (:usuario, :sobre, :nombre, :importe, :dia, :activo, CAST(:fecha AS timestamp) AT TIME ZONE 'Europe/Madrid', CAST(:fecha AS date)) RETURNING id
        """).param("usuario", usuarioId).param("sobre", sobre).param("nombre", nombre).param("importe", euros(importe))
        .param("dia", dia).param("fecha", creacion.atStartOfDay()).param("activo", activo).query(Long.class).single();
  }

  private Long guardarMovimiento(String tipo, String nombre, String importe, Long sobre, LocalDate fecha,
      Long gasto, LocalDate periodo) {
    return jdbc.sql("""
        INSERT INTO movimientos (usuario_id, sobre_id, tipo, concepto, importe, fecha,
          gasto_recurrente_id, periodo_recurrente, fecha_creacion)
        VALUES (:usuario, :sobre, :tipo, :nombre, :importe, :fecha, :gasto, :periodo, :creacion) RETURNING id
        """).param("usuario", usuarioId).param("sobre", sobre).param("tipo", tipo).param("nombre", nombre)
        .param("importe", euros(importe)).param("fecha", fecha).param("gasto", gasto).param("periodo", periodo)
        .param("creacion", RelojPruebas.marcaMadrid(fecha.atTime(10, 0))).query(Long.class).single();
  }

  private Long guardarObligacionHistorica(Tipo tipo, Long configuracion, Long movimiento) {
    // Las columnas de V9 bastan para recrear su forma tras V10. V13 admite nombre e importe nulos en ingresos.
    LocalDate programada = tipo == Tipo.GASTO ? FEBRERO.withDayOfMonth(5) : FEBRERO;
    var intento = RelojPruebas.marcaMadrid(programada.atTime(10, 0));
    boolean ejecutada = movimiento != null;
    Long id = jdbc.sql("""
        INSERT INTO %s_recurrentes_ejecuciones (%s_recurrente_id, periodo, fecha_programada,
           estado, numero_intentos, fecha_ultimo_intento, fecha_ejecucion, ultimo_error, movimiento_id)
        VALUES (:config, :periodo, :fecha, :estado, 1, :intento, :ejecucion, :error, :movimiento) RETURNING id
        """.formatted(tipo.tabla, tipo.origen)).param("config", configuracion).param("periodo", FEBRERO)
        .param("fecha", programada).param("estado", ejecutada ? "EJECUTADO" : "PENDIENTE").param("intento", intento)
        .param("ejecucion", ejecutada ? intento : null).param("error", ejecutada ? null : "Incidencia histórica")
        .param("movimiento", movimiento).query(Long.class).single();
    assertThat(jdbc.sql("""
        INSERT INTO %s_recurrentes_ejecuciones_intentos (ejecucion_id, fecha_intento, resultado, error)
        VALUES (:id, :intento, :resultado, :error)
        """.formatted(tipo.tabla)).param("id", id).param("intento", intento)
        .param("resultado", ejecutada ? "EJECUTADO" : "FALLIDO")
        .param("error", ejecutada ? null : "Incidencia histórica").update()).isOne();
    return id;
  }

  private Estado estado() {
    return new Estado(filas("SELECT * FROM ingresos_recurrentes WHERE usuario_id = :usuario ORDER BY id"),
        filas("SELECT * FROM gastos_recurrentes WHERE usuario_id = :usuario ORDER BY id"),
        filas("SELECT * FROM sobres WHERE usuario_id = :usuario ORDER BY id"), obligaciones(Tipo.INGRESO),
        obligaciones(Tipo.GASTO), intentos(Tipo.INGRESO), intentos(Tipo.GASTO),
        filas("SELECT * FROM movimientos WHERE usuario_id = :usuario ORDER BY id"),
        filas("SELECT * FROM movimientos_presupuesto WHERE usuario_id = :usuario ORDER BY id"),
        filas("SELECT * FROM notificaciones WHERE usuario_id = :usuario ORDER BY id"),
        presupuesto.consultarSaldos(usuarioId));
  }

  private List<Map<String, Object>> obligaciones(Tipo tipo) {
    return filas("""
        SELECT e.* FROM %s_recurrentes_ejecuciones e JOIN %s_recurrentes r ON r.id = e.%s_recurrente_id
        WHERE r.usuario_id = :usuario ORDER BY e.periodo, e.id
        """.formatted(tipo.tabla, tipo.tabla, tipo.origen));
  }

  private List<Map<String, Object>> intentos(Tipo tipo) {
    return filas("""
        SELECT i.* FROM %s_recurrentes_ejecuciones_intentos i
        JOIN %s_recurrentes_ejecuciones e ON i.ejecucion_id = e.id
        JOIN %s_recurrentes r ON r.id = e.%s_recurrente_id
        WHERE r.usuario_id = :usuario ORDER BY i.id
        """.formatted(tipo.tabla, tipo.tabla, tipo.tabla, tipo.origen));
  }

  private List<Map<String, Object>> filas(String consulta) {
    var filas = jdbc.sql(consulta).param("usuario", usuarioId).query().listOfRows();
    filas.forEach(fila -> fila.replaceAll((columna, valor) -> switch (valor) {
      case Date fecha -> fecha.toLocalDate();
      case Timestamp momento -> momento.toInstant();
      case null, default -> valor;
    }));
    return filas;
  }

  private static Map<String, Object> configuracion(List<Map<String, Object>> filas, Long id) {
    return filas.stream().filter(fila -> id.equals(fila.get("id"))).findFirst().orElseThrow();
  }

  private static void comprobarFinanzasIguales(Estado antes, Estado despues) {
    comprobarSinApuntesNuevos(antes, despues);
    assertThat(despues.intentosIngreso()).isEqualTo(antes.intentosIngreso());
    assertThat(despues.intentosGasto()).isEqualTo(antes.intentosGasto());
    assertThat(despues.avisos()).isEqualTo(antes.avisos());
  }

  private static void comprobarSinApuntesNuevos(Estado antes, Estado despues) {
    assertThat(despues.movimientos()).isEqualTo(antes.movimientos());
    assertThat(despues.presupuestarios()).isEqualTo(antes.presupuestarios());
    assertThat(despues.saldos()).isEqualTo(antes.saldos());
  }

  private static void comprobarSaldos(Estado estado, String sinAsignar, Map<Long, BigDecimal> sobres) {
    assertThat(estado.saldos().sinAsignar()).isEqualByComparingTo(sinAsignar);
    assertThat(estado.saldos().saldosSobres()).containsOnlyKeys(sobres.keySet());
    sobres.forEach((id, saldo) -> assertThat(estado.saldos().saldosSobres().get(id)).isEqualByComparingTo(saldo));
  }

  private static List<LocalDate> meses(LocalDate primero, LocalDate ultimo) {
    return Stream.iterate(primero, mes -> !mes.isAfter(ultimo), mes -> mes.plusMonths(1)).toList();
  }

  private static List<Snapshot> snapshotsEsperados(List<LocalDate> periodos, int dia, String nombre, String importe,
      Long sobre) {
    return periodos.stream().map(periodo -> new Snapshot(periodo,
        periodo.withDayOfMonth(Math.min(dia, YearMonth.from(periodo).lengthOfMonth())), nombre, euros(importe), sobre))
        .toList();
  }

  private static List<Snapshot> snapshots(List<Map<String, Object>> filas) {
    return filas.stream().map(fila -> new Snapshot((LocalDate) fila.get("periodo"),
        (LocalDate) fila.get("fecha_programada"), (String) fila.get("nombre"), (BigDecimal) fila.get("importe"),
        (Long) fila.get("sobre_id"))).toList();
  }

  private static BigDecimal euros(String importe) {
    return new BigDecimal(importe).setScale(2);
  }

  private enum Tipo {
    INGRESO("ingresos", "ingreso"),
    GASTO("gastos", "gasto");

    private final String tabla;
    private final String origen;

    Tipo(String tabla, String origen) {
      this.tabla = tabla;
      this.origen = origen;
    }
  }

  private record BajaSobre(Long sobre, Long gasto) {}
  private record Snapshot(LocalDate periodo, LocalDate fechaProgramada, String nombre, BigDecimal importe, Long sobre) {}

  private record Estado(List<Map<String, Object>> ingresos, List<Map<String, Object>> gastos,
      List<Map<String, Object>> sobres, List<Map<String, Object>> obligacionesIngreso,
      List<Map<String, Object>> obligacionesGasto, List<Map<String, Object>> intentosIngreso,
      List<Map<String, Object>> intentosGasto, List<Map<String, Object>> movimientos,
      List<Map<String, Object>> presupuestarios, List<Map<String, Object>> avisos, SaldosPresupuesto saldos) {
    private List<Map<String, Object>> obligaciones(Tipo tipo) {
      return tipo == Tipo.INGRESO ? obligacionesIngreso : obligacionesGasto;
    }

    private List<Map<String, Object>> intentos(Tipo tipo) {
      return tipo == Tipo.INGRESO ? intentosIngreso : intentosGasto;
    }
  }
}

@SpringBootTest(properties = "spring.flyway.target=17")
@IsolatedPostgres
@Import(RelojPruebas.Configuracion.class)
class RecuperacionHistoricaV17Tests {

  @Autowired private ApplicationContext contexto;
  private RecuperacionHistoricaTests escenario;

  @BeforeEach
  void prepararEscenarioHistorico() {
    escenario = new RecuperacionHistoricaTests();
    contexto.getAutowireCapableBeanFactory().autowireBean(escenario);
    escenario.prepararUsuario();
  }

  @ParameterizedTest
  @EnumSource(value = RecuperacionHistoricaTests.Discrepancia.class, names = {"TITULAR", "TIPO"})
  void conciliaSoloUnApunteAcreditado(RecuperacionHistoricaTests.Discrepancia discrepancia) {
    escenario.conciliaSoloUnApunteAcreditado(discrepancia);
  }
}
