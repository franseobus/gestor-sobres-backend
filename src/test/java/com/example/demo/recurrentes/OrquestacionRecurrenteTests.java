package com.example.demo.recurrentes;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.demo.CicloRecurrenteUsuario;
import com.example.demo.recurrente.CorteRecurrente;
import com.example.demo.EjecucionRecurrentesOrquestador;
import com.example.demo.gasto.GastoRecurrenteEjecucion;
import com.example.demo.gasto.GastoRecurrenteEjecucionIntento;
import com.example.demo.gasto.GastoRecurrenteEjecucionIntentoRepository;
import com.example.demo.gasto.GastoRecurrenteEjecucionRepository;
import com.example.demo.gasto.GastoRecurrenteEjecucionService;
import com.example.demo.gasto.ResultadoGastoRecurrenteIntento;
import com.example.demo.ingreso.IngresoRecurrenteEjecucion;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionIntento;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionIntentoRepository;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionIntentoService;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionRepository;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionService;
import com.example.demo.ingreso.ResultadoIngresoRecurrenteIntento;
import com.example.demo.presupuesto.MovimientoPresupuesto;
import com.example.demo.presupuesto.MovimientoPresupuestoRepository;
import com.example.demo.presupuesto.MovimientoPresupuestoService;
import com.example.demo.presupuesto.MovimientoPresupuestoService.SaldosPresupuesto;
import com.example.demo.support.EjecutorConcurrente;
import com.example.demo.support.IsolatedPostgres;
import com.example.demo.support.RelojPruebas;
import com.example.demo.usuario.UsuarioRepository;
import com.example.demo.usuario.UsuarioService;
import com.example.demo.usuario.dto.RegistroUsuarioRequest;

@SpringBootTest(properties = "spring.datasource.hikari.connection-init-sql=SET statement_timeout = '30s'")
@IsolatedPostgres
@Import(RelojPruebas.Configuracion.class)
class OrquestacionRecurrenteTests {

  private static final LocalDate DIA_UNO = LocalDate.of(2026, 2, 1);
  private static final LocalDate DIA_DOS = DIA_UNO.plusDays(1);
  private static final int LIMITE_SEGUNDOS = 12;
  private static final String MENSUAL = "Asignación mensual 2026-02";
  private static final String FALLO_GENERACION = "Fallo técnico sintético al generar el ingreso";
  private static final String ERROR_INGRESO_SEGURO = "No se pudo ejecutar el ingreso recurrente.";
  private static final String ERROR_GASTO_SEGURO = "No se pudo ejecutar el gasto recurrente.";
  private static final String FALLO_INGRESO = "Fallo técnico sintético después de escribir el abono";
  private static final String FALLO_ASIGNACION = "Fallo técnico sintético al guardar la segunda asignación";
  private static final String FALLO_GENERACION_GASTO = "Fallo técnico sintético al generar el tercer gasto";
  private static final String FALLO_GASTO = "Fallo técnico sintético después de escribir el cargo";
  private static final String SIN_FONDOS = "No hay saldo suficiente para realizar este gasto.";

  @Autowired private UsuarioService usuarios;
  @Autowired private UsuarioRepository usuarioRepository;
  @Autowired private IngresoRecurrenteEjecucionIntentoService intentoIngreso;
  @Autowired private CicloRecurrenteUsuario cicloUsuario;
  @Autowired private MovimientoPresupuestoService presupuesto;
  @Autowired private PlatformTransactionManager gestorTransacciones;
  @Autowired private JdbcClient jdbc;
  @Autowired private RelojPruebas reloj;

  @MockitoSpyBean private IngresoRecurrenteEjecucionService ingresos;
  @MockitoSpyBean private GastoRecurrenteEjecucionService gastos;
  @MockitoSpyBean private IngresoRecurrenteEjecucionRepository obligacionesIngreso;
  @MockitoSpyBean private IngresoRecurrenteEjecucionIntentoRepository intentosIngreso;
  @MockitoSpyBean private MovimientoPresupuestoRepository movimientosPresupuesto;
  @MockitoSpyBean private GastoRecurrenteEjecucionRepository obligacionesGasto;
  @MockitoSpyBean private GastoRecurrenteEjecucionIntentoRepository intentosGasto;

  private EjecucionRecurrentesOrquestador orquestador;

  @BeforeEach
  void prepararBaseParaElCicloGlobal() {
    // Este contexto de Testcontainers es exclusivo de esta clase por sus espías de Spring.
    jdbc.sql("TRUNCATE TABLE usuarios RESTART IDENTITY CASCADE").update();
    orquestador = new EjecucionRecurrentesOrquestador(cicloUsuario, usuarioRepository);
  }

  @Test
  void unFalloDeGeneracionDeIngresosSoloDebeDetenerAlUsuarioAfectado() {
    var anterior = crearCiclo();
    var afectado = crearCiclo();
    var posterior = crearCiclo();
    Long segundoIngreso = crearIngreso(afectado.usuario(), "Segundo ingreso", "10", DIA_UNO.atTime(1, 0));
    guardarFondos(afectado.usuario(), "80");
    var antes = leerEstado(afectado.usuario());
    var terminacion = new AtomicInteger(-1);
    doAnswer(invocacion -> {
      assertThat(leerObligaciones(afectado.usuario())).containsExactly(pendiente("INGRESO", "Ingreso mensual"));
      registrarTerminacion(terminacion);
      throw new IllegalStateException(FALLO_GENERACION);
    }).when(obligacionesIngreso).save(argThat((IngresoRecurrenteEjecucion obligacion) ->
        obligacion != null && segundoIngreso.equals(obligacion.getIngresoRecurrente().getId())));

    ejecutarCiclo(DIA_UNO, true);

    assertThat(terminacion.get()).isEqualTo(TransactionSynchronization.STATUS_ROLLED_BACK);
    assertAll(
        () -> assertThat(leerEstado(afectado.usuario())).as("el usuario con fallo conserva su estado").isEqualTo(antes),
        () -> comprobarCicloCompleto(anterior, DIA_UNO),
        () -> comprobarCicloCompleto(posterior, DIA_UNO));
  }

  @Test
  void unFalloAlEjecutarUnIngresoNoDebeDarPasoAAsignacionesNiGastosDeEseUsuario() {
    var anterior = crearCiclo();
    var afectado = crearCiclo();
    var posterior = crearCiclo();
    ingresos.generarObligaciones(DIA_UNO);
    assertThat(intentoIngreso.intentarEjecutar(idObligacionIngreso(anterior.ingreso()), DIA_UNO)).isTrue();
    var consultarAbonoConfirmado = jdbc.sql("""
        SELECT * FROM movimientos WHERE ingreso_recurrente_id = :ingreso
        """).param("ingreso", anterior.ingreso());
    var abonoConfirmado = consultarAbonoConfirmado.query().singleRow();
    guardarFondos(afectado.usuario(), "80");
    var antes = leerEstado(afectado.usuario());
    var terminacion = fallarAlGuardarExitoDelIngreso(afectado.usuario(), afectado.ingreso());

    ejecutarCiclo(DIA_UNO, true);

    assertThat(terminacion.get()).isEqualTo(TransactionSynchronization.STATUS_ROLLED_BACK);
    var estado = leerEstado(afectado.usuario());
    assertAll(
        () -> assertThat(consultarAbonoConfirmado.query().singleRow()).isEqualTo(abonoConfirmado),
        () -> comprobarCicloCompleto(anterior, DIA_UNO),
        () -> comprobarCicloCompleto(posterior, DIA_UNO),
        () -> comprobarFalloIngreso(estado),
        () -> assertThat(estado.obligaciones()).as("generación de gastos tras un fallo del ingreso")
            .containsExactly(fallida("INGRESO", "Ingreso mensual", ERROR_INGRESO_SEGURO)),
        () -> assertThat(estado.movimientos()).isEqualTo(antes.movimientos()),
        () -> assertThat(estado.asignaciones()).isEqualTo(antes.asignaciones()),
        () -> assertThat(estado.saldos()).isEqualTo(antes.saldos()));
  }

  @Test
  void unFalloEnAsignacionesRevierteLaFaseYDebeImpedirGenerarYEjecutarGastos() {
    var afectado = crearCiclo();
    Long segundoSobre = crearSobre(afectado.usuario(), "Segundo sobre", "30", 2);
    var sano = crearCiclo();
    var terminacion = new AtomicInteger(-1);
    doAnswer(invocacion -> {
      assertThat(leerAsignaciones(afectado.usuario())).containsExactly(mensual(afectado.sobre(), "60", DIA_UNO));
      assertThat(leerObligaciones(afectado.usuario())).containsExactly(ejecutada("INGRESO", "Ingreso mensual", 1));
      registrarTerminacion(terminacion);
      throw new IllegalStateException(FALLO_ASIGNACION);
    }).when(movimientosPresupuesto).save(argThat((MovimientoPresupuesto movimiento) ->
        movimiento != null && segundoSobre.equals(movimiento.getSobre().getId())
            && MENSUAL.equals(movimiento.getConcepto())));

    ejecutarCiclo(DIA_UNO, true);

    assertThat(terminacion.get()).isEqualTo(TransactionSynchronization.STATUS_ROLLED_BACK);
    var estado = leerEstado(afectado.usuario());
    assertAll(
        () -> comprobarCicloCompleto(sano, DIA_UNO),
        () -> assertThat(estado.movimientos()).containsExactly(ingresoMensual(DIA_UNO)),
        () -> assertThat(estado.asignaciones()).as("ninguna escritura presupuestaria de fases posteriores").isEmpty(),
        () -> assertThat(estado.obligaciones()).containsExactly(ejecutada("INGRESO", "Ingreso mensual", 1)),
        () -> assertThat(estado.intentos()).containsExactly(exito("INGRESO", "Ingreso mensual")),
        () -> assertThat(estado.avisos()).isEmpty(),
        () -> comprobarSaldos(estado, "100", Map.of(afectado.sobre(), monto("0"), segundoSobre, monto("0"))));
  }

  @Test
  void unFalloDeGeneracionDeGastosConservaElIngresoYLasAsignacionesYAislaAlUsuario() {
    var afectado = crearCiclo();
    var sano = crearCiclo();
    var obligacionConfirmada = pendiente("GASTO", "Gasto mensual");
    assertThat(gastos.generarObligaciones(afectado.usuario(), DIA_UNO)).isOne();
    assertThat(leerObligaciones(afectado.usuario())).containsExactly(obligacionConfirmada);
    crearGasto(afectado.usuario(), afectado.sobre(), "Segundo gasto", "15", 1);
    crearGasto(afectado.usuario(), afectado.sobre(), "Tercer gasto", "10", 2);
    var terminacion = new AtomicInteger(-1);
    doAnswer(invocacion -> {
      assertThat(leerObligaciones(afectado.usuario())).containsExactly(ejecutada("INGRESO", "Ingreso mensual", 1),
          obligacionConfirmada, pendiente("GASTO", "Segundo gasto"));
      registrarTerminacion(terminacion);
      throw new IllegalStateException(FALLO_GENERACION_GASTO);
    }).when(obligacionesGasto).save(argThat((GastoRecurrenteEjecucion obligacion) ->
        obligacion != null && "Tercer gasto".equals(obligacion.getNombre())));

    ejecutarCiclo(DIA_UNO, false);

    assertThat(terminacion.get()).isEqualTo(TransactionSynchronization.STATUS_ROLLED_BACK);
    var estado = leerEstado(afectado.usuario());
    assertAll(
        () -> assertThat(estado.movimientos()).containsExactly(ingresoMensual(DIA_UNO)),
        () -> assertThat(estado.asignaciones()).containsExactly(mensual(afectado.sobre(), "60", DIA_UNO)),
        () -> assertThat(estado.obligaciones()).containsExactly(
            ejecutada("INGRESO", "Ingreso mensual", 1), obligacionConfirmada),
        () -> assertThat(estado.intentos()).containsExactly(exito("INGRESO", "Ingreso mensual")),
        () -> assertThat(estado.avisos()).isEmpty(),
        () -> comprobarSaldos(estado, "40", Map.of(afectado.sobre(), monto("60"))),
        () -> comprobarCicloCompleto(sano, DIA_UNO));
  }

  @Test
  void unFalloTecnicoDeGastoDetieneLaFaseYLiberaElTurnoParaRecuperarla() throws Exception {
    var afectado = crearCiclo();
    var sano = crearCiclo();
    String nombreFallido = "Gasto con fallo técnico";
    String nombrePosterior = "Gasto posterior";
    crearGasto(afectado.usuario(), afectado.sobre(), nombreFallido, "30", 1);
    crearGasto(afectado.usuario(), afectado.sobre(), nombrePosterior, "10", 2);
    var gastoPrevio = new Apunte(afectado.sobre(), "GASTO", "Gasto mensual", monto("20"), DIA_UNO);
    var cargoFallido = new Apunte(afectado.sobre(), "GASTO", nombreFallido, monto("30"), DIA_UNO);
    var terminacion = new AtomicInteger(-1);
    doAnswer(invocacion -> {
      assertThat(leerMovimientos(afectado.usuario())).containsExactly(
          ingresoMensual(DIA_UNO), gastoPrevio, cargoFallido);
      registrarTerminacion(terminacion);
      throw new IllegalStateException(FALLO_GASTO);
    }).when(intentosGasto).save(argThat((GastoRecurrenteEjecucionIntento intento) ->
        intento != null && terminacion.get() == -1 && intento.getResultado() == ResultadoGastoRecurrenteIntento.EJECUTADO
            && nombreFallido.equals(intento.getEjecucion().getNombre())));

    ejecutarCiclo(DIA_UNO, true);

    assertThat(terminacion.get()).isEqualTo(TransactionSynchronization.STATUS_ROLLED_BACK);
    var estado = leerEstado(afectado.usuario());
    var intentoFallido = new Intento("GASTO", nombreFallido, "FALLIDO", ERROR_GASTO_SEGURO);
    var avisoFallido = new Aviso("GASTO_RECURRENTE_FALLIDO", "FALLIDO",
        "No se pudo ejecutar «" + nombreFallido + "». " + ERROR_GASTO_SEGURO);
    assertAll(
        () -> assertThat(estado.movimientos()).containsExactly(ingresoMensual(DIA_UNO), gastoPrevio),
        () -> assertThat(estado.asignaciones()).containsExactly(mensual(afectado.sobre(), "60", DIA_UNO)),
        () -> assertThat(estado.obligaciones()).containsExactlyInAnyOrder(
            ejecutada("INGRESO", "Ingreso mensual", 1), ejecutada("GASTO", "Gasto mensual", 1),
            fallida("GASTO", nombreFallido, ERROR_GASTO_SEGURO), pendiente("GASTO", nombrePosterior)),
        () -> assertThat(estado.intentos()).containsExactly(
            exito("INGRESO", "Ingreso mensual"), exito("GASTO", "Gasto mensual"), intentoFallido),
        () -> assertThat(estado.avisos()).containsExactly(avisoFallido),
        () -> comprobarSaldos(estado, "40", Map.of(afectado.sobre(), monto("40"))),
        () -> comprobarCicloCompleto(sano, DIA_UNO));

    try (var ejecutor = new EjecutorConcurrente()) {
      var reintento = ejecutor.submit(() -> {
        ejecutarCiclo(DIA_DOS, false);
        return null;
      });
      reintento.get(LIMITE_SEGUNDOS, SECONDS);
    }

    var recuperado = leerEstado(afectado.usuario());
    assertThat(recuperado.movimientos()).containsExactly(ingresoMensual(DIA_UNO), gastoPrevio,
        new Apunte(afectado.sobre(), "GASTO", nombreFallido, monto("30"), DIA_UNO),
        new Apunte(afectado.sobre(), "GASTO", nombrePosterior, monto("10"), DIA_UNO));
    assertThat(recuperado.asignaciones()).isEqualTo(estado.asignaciones());
    assertThat(recuperado.obligaciones()).containsExactlyInAnyOrder(
        ejecutada("INGRESO", "Ingreso mensual", 1), ejecutada("GASTO", "Gasto mensual", 1),
        ejecutada("GASTO", nombreFallido, 2), ejecutada("GASTO", nombrePosterior, 1));
    assertThat(recuperado.intentos()).containsExactly(
        exito("INGRESO", "Ingreso mensual"), exito("GASTO", "Gasto mensual"),
        intentoFallido, exito("GASTO", nombreFallido), exito("GASTO", nombrePosterior));
    assertThat(recuperado.avisos()).containsExactly(avisoFallido,
        new Aviso("GASTO_RECURRENTE_RECUPERADO", "EJECUTADO",
            "El gasto recurrente «" + nombreFallido + "» se ha ejecutado correctamente después de 1 intento(s) fallido(s)."));
    comprobarSaldos(recuperado, "40", Map.of(afectado.sobre(), monto("0")));

    ejecutarCiclo(DIA_DOS, true);

    assertThat(leerEstado(afectado.usuario())).isEqualTo(recuperado);
    comprobarCicloCompleto(sano, DIA_UNO);
  }

  @Test
  void unGastoSinFondosQuedaPendienteYNoImpideIntentarElSiguiente() {
    Long usuario = crearUsuario();
    Long sobre = crearSobre(usuario, "Principal", "80", 1);
    crearIngreso(usuario, "Ingreso limitado", "40", DIA_UNO.atStartOfDay());
    crearIngreso(usuario, "Previsión del mes siguiente", "40", DIA_UNO.plusMonths(1).atStartOfDay());
    crearGasto(usuario, sobre, "Gasto sin fondos", "50", 0);
    crearGasto(usuario, sobre, "Gasto viable", "20", 1);

    ejecutarCiclo(DIA_UNO, true);

    var estado = leerEstado(usuario);
    assertThat(estado.movimientos()).containsExactly(
        new Apunte(null, "INGRESO", "Ingreso limitado", monto("40"), DIA_UNO),
        new Apunte(sobre, "GASTO", "Gasto viable", monto("20"), DIA_UNO));
    assertThat(estado.asignaciones()).containsExactly(mensual(sobre, "40", DIA_UNO));
    assertThat(estado.obligaciones()).containsExactlyInAnyOrder(
        ejecutada("INGRESO", "Ingreso limitado", 1), fallida("GASTO", "Gasto sin fondos", SIN_FONDOS),
        ejecutada("GASTO", "Gasto viable", 1));
    assertThat(estado.intentos()).containsExactly(
        exito("INGRESO", "Ingreso limitado"), new Intento("GASTO", "Gasto sin fondos", "FALLIDO", SIN_FONDOS),
        exito("GASTO", "Gasto viable"));
    assertThat(estado.avisos()).containsExactly(new Aviso("GASTO_RECURRENTE_FALLIDO", "FALLIDO",
        "No se pudo ejecutar «Gasto sin fondos». " + SIN_FONDOS));
    comprobarSaldos(estado, "0", Map.of(sobre, monto("20")));
  }

  @Test
  void elCicloSiguienteRecuperaUnIngresoFallidoSinDuplicarEjecucionesConfirmadas() {
    Long usuario = crearUsuario();
    Long sobre = crearSobre(usuario, "Principal", "60", 1);
    Long ingreso = crearIngreso(usuario, "Ingreso mensual", "100", DIA_UNO.atStartOfDay());
    var terminacion = fallarAlGuardarExitoDelIngreso(usuario, ingreso);

    ejecutarCiclo(DIA_UNO, true);

    assertThat(terminacion.get()).isEqualTo(TransactionSynchronization.STATUS_ROLLED_BACK);
    var trasFallo = leerEstado(usuario);
    comprobarFalloIngreso(trasFallo);
    assertThat(trasFallo.movimientos()).isEmpty();
    assertThat(trasFallo.asignaciones()).isEmpty();
    comprobarSaldos(trasFallo, "0", Map.of(sobre, monto("0")));

    ejecutarCiclo(DIA_DOS, true);

    var recuperado = leerEstado(usuario);
    assertThat(recuperado.movimientos()).containsExactly(ingresoMensual(DIA_UNO));
    assertThat(recuperado.asignaciones()).containsExactly(mensual(sobre, "60", DIA_DOS));
    assertThat(recuperado.obligaciones()).containsExactly(ejecutada("INGRESO", "Ingreso mensual", 2));
    assertThat(recuperado.intentos()).containsExactly(new Intento("INGRESO", "Ingreso mensual", "FALLIDO", ERROR_INGRESO_SEGURO),
        exito("INGRESO", "Ingreso mensual"));
    assertThat(recuperado.avisos()).containsExactly(avisoIngresoFallido(), avisoIngresoRecuperado());
    comprobarSaldos(recuperado, "40", Map.of(sobre, monto("60")));

    ejecutarCiclo(DIA_DOS, true);
    ejecutarCiclo(DIA_DOS, false);

    assertThat(leerEstado(usuario)).isEqualTo(recuperado);
  }

  @ParameterizedTest
  @ValueSource(ints = {1, 2})
  void elCicloProgramadoEjecutaIngresosLuegoAsignacionesYLuegoGastos(int dia) {
    var usuario = crearCiclo();
    // Ya existen las obligaciones del día 1. Este escenario no depende de la recuperación histórica.
    ingresos.generarObligaciones(DIA_UNO);
    gastos.generarObligaciones(DIA_UNO);
    assertThat(leerObligaciones(usuario.usuario())).containsExactlyInAnyOrder(
        pendiente("INGRESO", "Ingreso mensual"), pendiente("GASTO", "Gasto mensual"));
    if (dia == 2) {
      var terminacion = fallarAlGuardarExitoDelIngreso(usuario.usuario(), usuario.ingreso());
      assertThat(ingresos.procesarEjecucionesPendientes(DIA_UNO)).isZero();
      assertThat(terminacion.get()).isEqualTo(TransactionSynchronization.STATUS_ROLLED_BACK);
      var antesDelReintento = leerEstado(usuario.usuario());
      comprobarFalloIngreso(antesDelReintento);
      assertThat(antesDelReintento.movimientos()).isEmpty();
      assertThat(antesDelReintento.asignaciones()).isEmpty();
    }

    LocalDate fecha = DIA_UNO.withDayOfMonth(dia);
    ejecutarCiclo(fecha, false);

    if (dia == 1) {
      comprobarCicloCompleto(usuario, fecha);
    } else {
      comprobarCicloCompleto(usuario, fecha, 2, List.of(
          new Intento("INGRESO", "Ingreso mensual", "FALLIDO", ERROR_INGRESO_SEGURO),
          exito("INGRESO", "Ingreso mensual"), exito("GASTO", "Gasto mensual")),
          List.of(avisoIngresoFallido(), avisoIngresoRecuperado()));
    }
    var confirmado = leerEstado(usuario.usuario());
    ejecutarCiclo(fecha, false);
    assertThat(leerEstado(usuario.usuario())).isEqualTo(confirmado);
  }

  @Test
  void otroCicloDelMismoUsuarioNoDebeCompletarFasesMientrasElPrimeroEstaEntreIngresosYAsignaciones()
      throws Exception {
    var usuario = crearCiclo();
    var ingresoConfirmado = new CompletableFuture<Void>();
    var continuarPrimero = new CountDownLatch(1);
    pausarDespuesDeIngresos(usuario.usuario(), ingresoConfirmado, continuarPrimero);

    Estado duranteSolapamiento;
    try (var ejecutor = new EjecutorConcurrente()) {
      var primero = ejecutor.submit(() -> {
        ejecutarCiclo(DIA_UNO, true);
        return null;
      });
      try {
        ingresoConfirmado.get(LIMITE_SEGUNDOS, SECONDS);
        assertThat(leerMovimientos(usuario.usuario())).containsExactly(ingresoMensual(DIA_UNO));
        var hiloSegundo = new CompletableFuture<Thread>();
        var segundo = ejecutor.submit(() -> {
          hiloSegundo.complete(Thread.currentThread());
          ejecutarCiclo(DIA_DOS, false);
          return null;
        });

        esperarEnTurno(segundo, hiloSegundo.get(LIMITE_SEGUNDOS, SECONDS));
        duranteSolapamiento = leerEstado(usuario.usuario());
        verify(ingresos, never()).generarObligacionesDelCiclo(usuario.usuario(), new CorteRecurrente(DIA_DOS));

        continuarPrimero.countDown();
        primero.get(LIMITE_SEGUNDOS, SECONDS);
        segundo.get(LIMITE_SEGUNDOS, SECONDS);
      } finally {
        continuarPrimero.countDown();
      }
    }

    verify(ingresos).generarObligacionesDelCiclo(usuario.usuario(), new CorteRecurrente(DIA_DOS));
    verify(gastos).procesarPendientesDelCiclo(usuario.usuario(), new CorteRecurrente(DIA_DOS));
    comprobarCicloCompleto(usuario, DIA_UNO);
    assertAll(
        () -> assertThat(duranteSolapamiento.movimientos()).containsExactly(ingresoMensual(DIA_UNO)),
        () -> assertThat(duranteSolapamiento.asignaciones()).isEmpty(),
        () -> assertThat(duranteSolapamiento.obligaciones()).containsExactly(ejecutada("INGRESO", "Ingreso mensual", 1)));
  }

  @Test
  void interrumpirElSegundoCicloDetieneSuLoteYConservaLaEsperaDelTercero() throws Exception {
    var usuario = crearCiclo();
    var usuarioSiguiente = crearCiclo();
    var siguienteSinProcesar = leerEstado(usuarioSiguiente.usuario());
    var ingresoConfirmado = new CompletableFuture<Void>();
    var continuarPrimero = new CountDownLatch(1);
    pausarDespuesDeIngresos(usuario.usuario(), ingresoConfirmado, continuarPrimero);

    try (var ejecutor = new EjecutorConcurrente()) {
      var primero = ejecutor.submit(() -> {
        ejecutarEnFecha(DIA_UNO, () -> assertThat(cicloUsuario.procesar(usuario.usuario())).isTrue());
        return null;
      });
      try {
        ingresoConfirmado.get(LIMITE_SEGUNDOS, SECONDS);
        var hiloSegundo = new CompletableFuture<Thread>();
        var segundo = ejecutor.submit(() -> {
          hiloSegundo.complete(Thread.currentThread());
          ejecutarCiclo(DIA_DOS, false);
          return Thread.currentThread().isInterrupted();
        });

        Thread segundoHilo = hiloSegundo.get(LIMITE_SEGUNDOS, SECONDS);
        esperarEnTurno(segundo, segundoHilo);
        segundoHilo.interrupt();
        assertThat(segundo.get(LIMITE_SEGUNDOS, SECONDS)).as("marca de interrupción restaurada").isTrue();
        comprobarSoloIngresoConfirmado(usuario);
        assertThat(leerEstado(usuarioSiguiente.usuario())).isEqualTo(siguienteSinProcesar);
        verify(ingresos, never()).generarObligacionesDelCiclo(usuario.usuario(), new CorteRecurrente(DIA_DOS));
        verify(ingresos, never()).generarObligacionesDelCiclo(usuarioSiguiente.usuario(), new CorteRecurrente(DIA_DOS));

        var hiloTercero = new CompletableFuture<Thread>();
        var tercero = ejecutor.submit(() -> {
          hiloTercero.complete(Thread.currentThread());
          ejecutarEnFecha(DIA_DOS, () -> assertThat(cicloUsuario.procesar(usuario.usuario())).isTrue());
          return null;
        });
        esperarEnTurno(tercero, hiloTercero.get(LIMITE_SEGUNDOS, SECONDS));
        comprobarSoloIngresoConfirmado(usuario);
        verify(ingresos, never()).generarObligacionesDelCiclo(usuario.usuario(), new CorteRecurrente(DIA_DOS));

        continuarPrimero.countDown();
        primero.get(LIMITE_SEGUNDOS, SECONDS);
        tercero.get(LIMITE_SEGUNDOS, SECONDS);
      } finally {
        continuarPrimero.countDown();
      }
    }

    verify(ingresos).generarObligacionesDelCiclo(usuario.usuario(), new CorteRecurrente(DIA_DOS));
    verify(gastos).procesarPendientesDelCiclo(usuario.usuario(), new CorteRecurrente(DIA_DOS));
    comprobarCicloCompleto(usuario, DIA_UNO);
    assertThat(leerEstado(usuarioSiguiente.usuario())).isEqualTo(siguienteSinProcesar);

    ejecutarCiclo(DIA_DOS, true);

    comprobarCicloCompleto(usuario, DIA_UNO);
    comprobarCicloCompleto(usuarioSiguiente, DIA_DOS);
  }

  @Test
  void laMarcaDeInterrupcionImpideEmpezarLasFasesAunqueElTurnoEsteDisponible() throws Exception {
    var usuario = crearCiclo();
    var sinProcesar = leerEstado(usuario.usuario());

    try (var ejecutor = new EjecutorConcurrente()) {
      var interrumpido = ejecutor.submit(() -> {
        ejecutarEnFecha(DIA_UNO, () -> {
          Thread.currentThread().interrupt();
          assertThat(cicloUsuario.procesar(usuario.usuario())).isFalse();
          assertThat(Thread.currentThread().isInterrupted()).isTrue();
        });
        return null;
      });
      interrumpido.get(LIMITE_SEGUNDOS, SECONDS);
    }

    verify(ingresos, never()).generarObligacionesDelCiclo(usuario.usuario(), new CorteRecurrente(DIA_UNO));
    assertThat(leerEstado(usuario.usuario())).isEqualTo(sinProcesar);

    ejecutarCiclo(DIA_UNO, true);

    comprobarCicloCompleto(usuario, DIA_UNO);
  }

  @Test
  void dosUsuariosDistintosPuedenCompletarSusCiclosEnParalelo() throws Exception {
    var primero = crearCiclo();
    var segundo = crearCiclo();
    var ingresoConfirmado = new CompletableFuture<Void>();
    var continuarPrimero = new CountDownLatch(1);
    pausarDespuesDeIngresos(primero.usuario(), ingresoConfirmado, continuarPrimero);

    try (var ejecutor = new EjecutorConcurrente()) {
      var cicloPrimero = ejecutor.submit(() -> {
        ejecutarEnFecha(DIA_UNO, () -> cicloUsuario.procesar(primero.usuario()));
        return null;
      });
      try {
        ingresoConfirmado.get(LIMITE_SEGUNDOS, SECONDS);
        comprobarSoloIngresoConfirmado(primero);

        var cicloSegundo = ejecutor.submit(() -> {
          ejecutarEnFecha(DIA_UNO, () -> cicloUsuario.procesar(segundo.usuario()));
          return null;
        });
        cicloSegundo.get(LIMITE_SEGUNDOS, SECONDS);
        assertThat(cicloPrimero.isDone()).isFalse();
        comprobarSoloIngresoConfirmado(primero);
        comprobarCicloCompleto(segundo, DIA_UNO);
      } finally {
        continuarPrimero.countDown();
      }
      cicloPrimero.get(LIMITE_SEGUNDOS, SECONDS);
    }

    comprobarCicloCompleto(primero, DIA_UNO);
    comprobarCicloCompleto(segundo, DIA_UNO);
  }

  @Test
  void dosIntentosRecurrentesDeUsuariosDistintosPuedenProcesarseEnParalelo() throws Exception {
    var primero = crearCiclo();
    var segundo = crearCiclo();
    ingresos.generarObligaciones(DIA_UNO);
    Long ejecucionPrimero = idObligacionIngreso(primero.ingreso());
    Long ejecucionSegundo = idObligacionIngreso(segundo.ingreso());
    var primerIngresoEscrito = new CompletableFuture<Void>();
    var confirmarPrimero = new CountDownLatch(1);

    try (var ejecutor = new EjecutorConcurrente()) {
      var primeraTransaccion = ejecutor.submit(() -> {
        var transaccion = new TransactionTemplate(gestorTransacciones);
        transaccion.setTimeout(2 * LIMITE_SEGUNDOS);
        try {
          transaccion.executeWithoutResult(estado -> {
            assertThat(intentoIngreso.intentarEjecutar(ejecucionPrimero, DIA_UNO)).isTrue();
            primerIngresoEscrito.complete(null);
            esperarPermiso(confirmarPrimero);
          });
        } catch (RuntimeException | Error fallo) {
          primerIngresoEscrito.completeExceptionally(fallo);
          throw fallo;
        }
        return null;
      });
      try {
        primerIngresoEscrito.get(LIMITE_SEGUNDOS, SECONDS);
        var otroIntento = ejecutor.submit(() -> intentoIngreso.intentarEjecutar(ejecucionSegundo, DIA_UNO));
        assertThat(otroIntento.get(LIMITE_SEGUNDOS, SECONDS)).isTrue();
        assertThat(primeraTransaccion.isDone()).isFalse();
        assertThat(leerMovimientos(primero.usuario())).isEmpty();
        comprobarSoloIngresoConfirmado(segundo);
      } finally {
        confirmarPrimero.countDown();
      }
      primeraTransaccion.get(LIMITE_SEGUNDOS, SECONDS);
    }

    comprobarSoloIngresoConfirmado(primero);
    comprobarSoloIngresoConfirmado(segundo);
  }

  private AtomicInteger fallarAlGuardarExitoDelIngreso(Long usuario, Long ingreso) {
    var terminacion = new AtomicInteger(-1);
    doAnswer(invocacion -> {
      assertThat(leerMovimientos(usuario)).contains(ingresoMensual(DIA_UNO));
      registrarTerminacion(terminacion);
      throw new IllegalStateException(FALLO_INGRESO);
    }).when(intentosIngreso).save(argThat((IngresoRecurrenteEjecucionIntento intento) ->
        intento != null && terminacion.get() == -1 && intento.getResultado() == ResultadoIngresoRecurrenteIntento.EJECUTADO
            && ingreso.equals(intento.getEjecucion().getIngresoRecurrente().getId())));
    return terminacion;
  }

  private static void registrarTerminacion(AtomicInteger terminacion) {
    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
      @Override
      public void afterCompletion(int estado) {
        terminacion.set(estado);
      }
    });
  }

  private void pausarDespuesDeIngresos(Long usuarioId, CompletableFuture<Void> ingresoConfirmado,
      CountDownLatch continuar) {
    doAnswer(invocacion -> {
      Object resultado = invocacion.callRealMethod();
      if (ingresoConfirmado.complete(null)) {
        esperarPermiso(continuar);
      }
      return resultado;
    }).when(ingresos).procesarPendientesDelCiclo(usuarioId, new CorteRecurrente(DIA_UNO));
  }

  private void ejecutarCiclo(LocalDate fecha, boolean arranque) {
    ejecutarEnFecha(fecha, arranque
        ? orquestador::recuperarObligacionesAlArrancar
        : orquestador::procesarObligacionesDiarias);
  }

  private void ejecutarEnFecha(LocalDate fecha, Runnable operacion) {
    try (var alcance = reloj.fijar(RelojPruebas.marcaMadrid(fecha.atStartOfDay()).toInstant())) {
      operacion.run();
    }
  }

  private static void esperarPermiso(CountDownLatch puerta) {
    try {
      assertThat(puerta.await(2L * LIMITE_SEGUNDOS, SECONDS)).as("permiso de continuar").isTrue();
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new AssertionError("Ejecución de prueba interrumpida", ex);
    }
  }

  private static void esperarEnTurno(Future<?> ciclo, Thread hilo) {
    await().alias("ciclo a la espera del turno del usuario")
        .pollInSameThread().atMost(Duration.ofSeconds(LIMITE_SEGUNDOS)).until(() -> {
          assertThat(ciclo.isDone()).as("ciclo todavía en curso").isFalse();
          var pila = Arrays.asList(hilo.getStackTrace());
          return hilo.getState() == Thread.State.WAITING
              && pila.stream().anyMatch(marco -> marco.getClassName().equals(CicloRecurrenteUsuario.class.getName())
                  && marco.getMethodName().equals("procesar"))
              && pila.stream().anyMatch(marco -> marco.getClassName().equals(CompletableFuture.class.getName())
                  && marco.getMethodName().equals("get"));
        });
  }

  private Ciclo crearCiclo() {
    Long usuario = crearUsuario();
    Long sobre = crearSobre(usuario, "Principal", "60", 1);
    Long ingreso = crearIngreso(usuario, "Ingreso mensual", "100", DIA_UNO.atStartOfDay());
    crearGasto(usuario, sobre, "Gasto mensual", "20", 0);
    return new Ciclo(usuario, sobre, ingreso);
  }

  private Long crearUsuario() {
    return usuarios.registrarUsuario(new RegistroUsuarioRequest("Prueba de orquestación",
        "orquestacion-" + UUID.randomUUID() + "@example.test", "contrasena-sintetica")).id();
  }

  private Long crearSobre(Long usuario, String nombre, String presupuestoMensual, int prioridad) {
    return jdbc.sql("""
        INSERT INTO sobres (usuario_id, nombre, presupuesto_mensual, prioridad, activo, fecha_creacion)
        VALUES (:usuario, :nombre, :presupuesto, :prioridad, true, :creacion) RETURNING id
        """).param("usuario", usuario).param("nombre", nombre).param("presupuesto", monto(presupuestoMensual))
        .param("prioridad", prioridad).param("creacion", DIA_UNO.atStartOfDay()).query(Long.class).single();
  }

  private Long crearIngreso(Long usuario, String nombre, String importe, LocalDateTime creacion) {
    return jdbc.sql("""
        INSERT INTO ingresos_recurrentes (usuario_id, nombre, importe, dia_mes, activo, fecha_creacion, fecha_alta_negocio)
        VALUES (:usuario, :nombre, :importe, 1, true, CAST(:creacion AS timestamp) AT TIME ZONE 'Europe/Madrid', CAST(:creacion AS date)) RETURNING id
        """).param("usuario", usuario).param("nombre", nombre).param("importe", monto(importe))
        .param("creacion", creacion).query(Long.class).single();
  }

  private void crearGasto(Long usuario, Long sobre, String nombre, String importe, int hora) {
    assertThat(jdbc.sql("""
        INSERT INTO gastos_recurrentes (usuario_id, sobre_id, nombre, importe, dia_mes, activo, fecha_creacion, fecha_alta_negocio)
        VALUES (:usuario, :sobre, :nombre, :importe, 1, true, CAST(:creacion AS timestamp) AT TIME ZONE 'Europe/Madrid', CAST(:creacion AS date))
        """).param("usuario", usuario).param("sobre", sobre).param("nombre", nombre).param("importe", monto(importe))
        .param("creacion", DIA_UNO.atTime(hora, 0)).update()).isOne();
  }

  private void guardarFondos(Long usuario, String importe) {
    assertThat(jdbc.sql("""
        INSERT INTO movimientos (usuario_id, tipo, concepto, importe, fecha)
        VALUES (:usuario, 'INGRESO', 'Fondos preexistentes', :importe, :fecha)
        """).param("usuario", usuario).param("importe", monto(importe))
        .param("fecha", DIA_UNO.minusDays(1)).update()).isOne();
  }

  private Long idObligacionIngreso(Long ingreso) {
    return jdbc.sql("SELECT id FROM ingresos_recurrentes_ejecuciones WHERE ingreso_recurrente_id = :ingreso")
        .param("ingreso", ingreso).query(Long.class).single();
  }

  private void comprobarCicloCompleto(Ciclo datos, LocalDate fecha) {
    comprobarCicloCompleto(datos, fecha, 1,
        List.of(exito("INGRESO", "Ingreso mensual"), exito("GASTO", "Gasto mensual")), List.of());
  }

  private void comprobarCicloCompleto(Ciclo datos, LocalDate fecha, int intentosIngreso,
      List<Intento> intentosEsperados, List<Aviso> avisosEsperados) {
    var estado = leerEstado(datos.usuario());
    assertAll("ciclo del usuario " + datos.usuario(),
        () -> assertThat(estado.movimientos()).containsExactly(ingresoMensual(DIA_UNO),
            new Apunte(datos.sobre(), "GASTO", "Gasto mensual", monto("20"), DIA_UNO)),
        () -> assertThat(estado.asignaciones()).containsExactly(mensual(datos.sobre(), "60", fecha)),
        () -> assertThat(estado.obligaciones()).containsExactlyInAnyOrder(
            ejecutada("INGRESO", "Ingreso mensual", intentosIngreso), ejecutada("GASTO", "Gasto mensual", 1)),
        () -> assertThat(estado.intentos()).containsExactlyElementsOf(intentosEsperados),
        () -> assertThat(estado.avisos()).containsExactlyElementsOf(avisosEsperados),
        () -> comprobarSaldos(estado, "40", Map.of(datos.sobre(), monto("40"))));
  }

  private void comprobarSoloIngresoConfirmado(Ciclo datos) {
    var estado = leerEstado(datos.usuario());
    assertThat(estado.movimientos()).containsExactly(ingresoMensual(DIA_UNO));
    assertThat(estado.obligaciones()).containsExactly(ejecutada("INGRESO", "Ingreso mensual", 1));
    assertThat(estado.intentos()).containsExactly(exito("INGRESO", "Ingreso mensual"));
    assertThat(estado.asignaciones()).isEmpty();
    assertThat(estado.avisos()).isEmpty();
    comprobarSaldos(estado, "100", Map.of(datos.sobre(), monto("0")));
  }

  private void comprobarFalloIngreso(Estado estado) {
    assertThat(estado.obligaciones()).filteredOn(fila -> fila.tipo().equals("INGRESO"))
        .containsExactly(fallida("INGRESO", "Ingreso mensual", ERROR_INGRESO_SEGURO));
    assertThat(estado.intentos()).filteredOn(fila -> fila.tipo().equals("INGRESO"))
        .containsExactly(new Intento("INGRESO", "Ingreso mensual", "FALLIDO", ERROR_INGRESO_SEGURO));
    assertThat(estado.avisos()).containsExactly(avisoIngresoFallido());
  }

  private void comprobarSaldos(Estado estado, String sinAsignar, Map<Long, BigDecimal> saldosSobres) {
    assertThat(estado.saldos().sinAsignar()).as("dinero sin asignar").isEqualByComparingTo(sinAsignar);
    assertThat(estado.saldos().saldosSobres()).as("saldos reales").containsOnlyKeys(saldosSobres.keySet());
    saldosSobres.forEach((id, saldo) -> assertThat(estado.saldos().saldosSobres().get(id))
        .as("saldo real del sobre %s", id).isEqualByComparingTo(saldo));
  }

  private Estado leerEstado(Long usuario) {
    return new Estado(leerMovimientos(usuario), leerAsignaciones(usuario), leerObligaciones(usuario),
        leerIntentos(usuario), leerAvisos(usuario), presupuesto.consultarSaldos(usuario));
  }

  private List<Apunte> leerMovimientos(Long usuario) {
    return jdbc.sql("""
        SELECT sobre_id, tipo, concepto, importe, fecha FROM movimientos
        WHERE usuario_id = :usuario ORDER BY id
        """).param("usuario", usuario).query(Apunte.class).list();
  }

  private List<Apunte> leerAsignaciones(Long usuario) {
    return jdbc.sql("""
        SELECT sobre_id, tipo, concepto, importe, fecha FROM movimientos_presupuesto
        WHERE usuario_id = :usuario ORDER BY id
        """).param("usuario", usuario).query(Apunte.class).list();
  }

  private List<Obligacion> leerObligaciones(Long usuario) {
    return jdbc.sql("""
        SELECT 'INGRESO' AS tipo, e.nombre, e.periodo, e.estado, e.numero_intentos AS intentos,
               e.movimiento_id IS NOT NULL AS contabilizada, e.ultimo_error AS error
        FROM ingresos_recurrentes_ejecuciones e JOIN ingresos_recurrentes r ON r.id = e.ingreso_recurrente_id
        WHERE r.usuario_id = :usuario
        UNION ALL
        SELECT 'GASTO', e.nombre, e.periodo, e.estado, e.numero_intentos, e.movimiento_id IS NOT NULL, e.ultimo_error
        FROM gastos_recurrentes_ejecuciones e JOIN gastos_recurrentes r ON r.id = e.gasto_recurrente_id
        WHERE r.usuario_id = :usuario
        ORDER BY tipo DESC, periodo, nombre
        """).param("usuario", usuario).query(Obligacion.class).list();
  }

  private List<Intento> leerIntentos(Long usuario) {
    return jdbc.sql("""
        SELECT 'INGRESO' AS tipo, e.nombre, i.resultado, i.error, i.id
        FROM ingresos_recurrentes_ejecuciones_intentos i
        JOIN ingresos_recurrentes_ejecuciones e ON e.id = i.ejecucion_id
        JOIN ingresos_recurrentes r ON r.id = e.ingreso_recurrente_id
        WHERE r.usuario_id = :usuario
        UNION ALL
        SELECT 'GASTO', e.nombre, i.resultado, i.error, i.id
        FROM gastos_recurrentes_ejecuciones_intentos i
        JOIN gastos_recurrentes_ejecuciones e ON e.id = i.ejecucion_id
        JOIN gastos_recurrentes r ON r.id = e.gasto_recurrente_id
        WHERE r.usuario_id = :usuario
        ORDER BY tipo DESC, id
        """).param("usuario", usuario).query((fila, numero) ->
        new Intento(fila.getString("tipo"), fila.getString("nombre"), fila.getString("resultado"),
            fila.getString("error"))).list();
  }

  private List<Aviso> leerAvisos(Long usuario) {
    return jdbc.sql("""
        SELECT n.tipo, COALESCE(ingreso.resultado, gasto.resultado) AS resultado, n.mensaje
        FROM notificaciones n
        LEFT JOIN ingresos_recurrentes_ejecuciones_intentos ingreso ON ingreso.id = n.intento_ingreso_id
        LEFT JOIN gastos_recurrentes_ejecuciones_intentos gasto ON gasto.id = n.intento_gasto_id
        WHERE n.usuario_id = :usuario ORDER BY n.id
        """).param("usuario", usuario).query(Aviso.class).list();
  }

  private static Apunte ingresoMensual(LocalDate fecha) {
    return new Apunte(null, "INGRESO", "Ingreso mensual", monto("100"), fecha);
  }

  private static Apunte mensual(Long sobre, String importe, LocalDate fecha) {
    return new Apunte(sobre, "ASIGNACION", MENSUAL, monto(importe), fecha);
  }

  private static Obligacion pendiente(String tipo, String nombre) {
    return new Obligacion(tipo, nombre, DIA_UNO, "PENDIENTE", 0, false, null);
  }

  private static Obligacion ejecutada(String tipo, String nombre, int intentos) {
    return new Obligacion(tipo, nombre, DIA_UNO, "EJECUTADO", intentos, true, null);
  }

  private static Obligacion fallida(String tipo, String nombre, String motivo) {
    return new Obligacion(tipo, nombre, DIA_UNO, "PENDIENTE", 1, false, motivo);
  }

  private static Intento exito(String tipo, String nombre) {
    return new Intento(tipo, nombre, "EJECUTADO", null);
  }

  private static Aviso avisoIngresoFallido() {
    return new Aviso("INGRESO_RECURRENTE_FALLIDO", "FALLIDO", "No se pudo ejecutar «Ingreso mensual». " + ERROR_INGRESO_SEGURO);
  }

  private static Aviso avisoIngresoRecuperado() {
    return new Aviso("INGRESO_RECURRENTE_RECUPERADO", "EJECUTADO",
        "El ingreso recurrente «Ingreso mensual» se ha registrado correctamente después de 1 intento(s) fallido(s).");
  }

  private static BigDecimal monto(String importe) {
    return new BigDecimal(importe).setScale(2);
  }

  private record Ciclo(Long usuario, Long sobre, Long ingreso) {}
  private record Apunte(Long sobreId, String tipo, String concepto, BigDecimal importe, LocalDate fecha) {}
  private record Obligacion(String tipo, String nombre, LocalDate periodo, String estado, int intentos,
      boolean contabilizada, String error) {}
  private record Intento(String tipo, String nombre, String resultado, String error) {}
  private record Aviso(String tipo, String resultado, String mensaje) {}
  private record Estado(List<Apunte> movimientos, List<Apunte> asignaciones, List<Obligacion> obligaciones,
      List<Intento> intentos, List<Aviso> avisos, SaldosPresupuesto saldos) {}
}
