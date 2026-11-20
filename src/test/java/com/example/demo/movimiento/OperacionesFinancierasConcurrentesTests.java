package com.example.demo.movimiento;

import static com.example.demo.movimiento.TipoMovimiento.GASTO;
import static com.example.demo.movimiento.TipoMovimiento.INGRESO;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import com.example.demo.exception.CoberturaInsuficienteException;
import com.example.demo.gasto.EstadoGastoRecurrenteEjecucion;
import com.example.demo.gasto.GastoRecurrenteEjecucionIntentoService;
import com.example.demo.gasto.GastoRecurrenteEjecucionRepository;
import com.example.demo.gasto.GastoRecurrenteEjecucionService;
import com.example.demo.gasto.GastoService;
import com.example.demo.gasto.dto.GastoRequest;
import com.example.demo.ingreso.IngresoService;
import com.example.demo.ingreso.dto.IngresoRequest;
import com.example.demo.movimiento.dto.MovimientoRequest;
import com.example.demo.movimiento.dto.MovimientoResponse;
import com.example.demo.presupuesto.AsignacionMensualService;
import com.example.demo.presupuesto.MovimientoPresupuestoService;
import com.example.demo.presupuesto.dto.AsignarPresupuestoRequest;
import com.example.demo.presupuesto.dto.RetirarPresupuestoRequest;
import com.example.demo.presupuesto.dto.TransferirPresupuestoRequest;
import com.example.demo.sobre.SobreService;
import com.example.demo.sobre.dto.CrearSobreRequest;
import com.example.demo.support.EjecutorConcurrente;
import com.example.demo.support.IsolatedPostgres;
import com.example.demo.support.RelojPruebas;
import com.example.demo.usuario.BloqueoFinancieroUsuario;
import com.example.demo.usuario.UsuarioService;
import com.example.demo.usuario.dto.RegistroUsuarioRequest;

@SpringBootTest(properties = "spring.datasource.hikari.connection-init-sql=SET statement_timeout = '30s'")
@IsolatedPostgres
class OperacionesFinancierasConcurrentesTests {

  private static final LocalDate FECHA = LocalDate.of(2026, 1, 15);
  private static final int LIMITE_SEGUNDOS = 15;
  private static final BigDecimal CERO = new BigDecimal("0.00");

  @Autowired private UsuarioService usuarios;
  @Autowired private SobreService sobres;
  @Autowired private MovimientoService movimientos;
  @Autowired private MovimientoPresupuestoService presupuesto;
  @Autowired private AsignacionMensualService asignaciones;
  @Autowired private IngresoService ingresos;
  @Autowired private GastoService gastosRecurrentes;
  @Autowired private GastoRecurrenteEjecucionService ejecucionesGastos;
  @Autowired private GastoRecurrenteEjecucionIntentoService intentoGasto;
  @Autowired private GastoRecurrenteEjecucionRepository ejecucionGastoRepository;
  @Autowired private BloqueoFinancieroUsuario bloqueoFinanciero;
  @Autowired private PlatformTransactionManager gestorTransacciones;
  @Autowired private JdbcClient jdbc;

  private Long usuarioId;

  @BeforeEach
  void registrarUsuarioSintetico() {
    usuarioId = crearUsuario();
  }

  private Long crearUsuario() {
    return usuarios.registrarUsuario(new RegistroUsuarioRequest("Pruebas de concurrencia",
        "concurrencia-" + UUID.randomUUID() + "@example.test", "contrasena-sintetica")).id();
  }

  @Test
  void dosGastosNoPuedenConsumirDosVecesElSaldoDelMismoSobre() throws Exception {
    Long origen = crearSobre("Origen");
    crearMovimiento(INGRESO, "Ingreso", "100", origen);

    Resultado resultado = competir(
        () -> crearMovimiento(GASTO, "Gasto A", "60", origen),
        () -> crearMovimiento(GASTO, "Gasto B", "60", origen));

    comprobarFaltaCobertura(resultado, "20");
    String gastoConfirmado = resultado.primeraConfirmada() ? "Gasto A" : "Gasto B";
    comprobarEstado(resultado, 1, "0", Map.of(origen, euros("40")),
        List.of(apunte(origen, "INGRESO", "Ingreso", "100"),
            apunte(origen, "GASTO", gastoConfirmado, "60")), List.of());
  }

  @Test
  void dosAsignacionesNoPuedenConsumirDosVecesElDineroSinAsignar() throws Exception {
    Long sobreA = crearSobre("A");
    Long sobreB = crearSobre("B");
    crearMovimiento(INGRESO, "Ingreso", "100", null);

    Resultado resultado = competir(
        () -> presupuesto.asignar(usuarioId, new AsignarPresupuestoRequest(sobreA, euros("60"), "Asignación A")),
        () -> presupuesto.asignar(usuarioId, new AsignarPresupuestoRequest(sobreB, euros("60"), "Asignación B")));

    comprobarConflicto(resultado.rechazoSegunda(), "No hay suficiente dinero sin asignar");
    boolean confirmaA = resultado.primeraConfirmada();
    comprobarEstado(resultado, 1, "40",
        Map.of(sobreA, confirmaA ? euros("60") : CERO, sobreB, confirmaA ? CERO : euros("60")),
        List.of(apunte(null, "INGRESO", "Ingreso", "100")),
        List.of(apunte(confirmaA ? sobreA : sobreB, "ASIGNACION",
            confirmaA ? "Asignación A" : "Asignación B", "60")));
  }

  @Test
  void dosTransferenciasNoPuedenAgotarElMismoSobrePorDebajoDeCero() throws Exception {
    Long origen = crearSobre("Origen");
    Long destinoA = crearSobre("A");
    Long destinoB = crearSobre("B");
    crearMovimiento(INGRESO, "Ingreso", "100", origen);

    Resultado resultado = competir(
        () -> transferir(origen, destinoA, "60", "Transferencia A"),
        () -> transferir(origen, destinoB, "60", "Transferencia B"));

    comprobarConflicto(resultado.rechazoSegunda(), "El sobre de origen no tiene suficiente saldo");
    boolean confirmaA = resultado.primeraConfirmada();
    String concepto = confirmaA ? "Transferencia A" : "Transferencia B";
    comprobarEstado(resultado, 1, "0",
        Map.of(origen, euros("40"), destinoA, confirmaA ? euros("60") : CERO,
            destinoB, confirmaA ? CERO : euros("60")),
        List.of(apunte(origen, "INGRESO", "Ingreso", "100")),
        List.of(apunte(origen, "TRANSFERENCIA", concepto, "-60"),
            apunte(confirmaA ? destinoA : destinoB, "TRANSFERENCIA", concepto, "60")));
  }

  @Test
  void unGastoYUnaRetiradaNoPuedenConsumirDosVecesElSaldoDelSobre() throws Exception {
    Long origen = crearSobre("Origen");
    crearMovimiento(INGRESO, "Ingreso", "100", origen);

    Resultado resultado = competir(
        () -> crearMovimiento(GASTO, "Gasto", "60", origen),
        () -> presupuesto.retirar(usuarioId, new RetirarPresupuestoRequest(origen, euros("60"), "Retirada")));

    comprobarConflicto(resultado.rechazoSegunda(), "El sobre no tiene suficiente saldo para retirar esa cantidad");
    Apunte ingreso = apunte(origen, "INGRESO", "Ingreso", "100");
    boolean confirmaGasto = resultado.primeraConfirmada();
    comprobarEstado(resultado, 1, confirmaGasto ? "0" : "60", Map.of(origen, euros("40")),
        confirmaGasto ? List.of(ingreso, apunte(origen, "GASTO", "Gasto", "60")) : List.of(ingreso),
        confirmaGasto ? List.of() : List.of(apunte(origen, "RETIRADA", "Retirada", "-60")));
  }

  @Test
  void reducirUnIngresoYRegistrarUnGastoConcurrenPorElSaldoDelSobre() throws Exception {
    Long origen = crearSobre("Origen");
    Long ingresoId = crearMovimiento(INGRESO, "Ingreso", "100", origen);

    Resultado resultado = competir(
        () -> movimientos.actualizarMovimiento(usuarioId, ingresoId,
            solicitud(INGRESO, "Ingreso editado", "60", origen)),
        () -> crearMovimiento(GASTO, "Gasto", "70", origen));

    comprobarFaltaCobertura(resultado, "10");
    boolean confirmaEdicion = resultado.primeraConfirmada();
    comprobarEstado(resultado, 1, "0", Map.of(origen, euros(confirmaEdicion ? "60" : "30")),
        confirmaEdicion ? List.of(apunte(origen, "INGRESO", "Ingreso editado", "60"))
            : List.of(apunte(origen, "INGRESO", "Ingreso", "100"), apunte(origen, "GASTO", "Gasto", "70")),
        List.of());
  }

  @Test
  void permiteDosTransferenciasConcurrentesSiElSaldoCubreAmbas() throws Exception {
    Long origen = crearSobre("Origen");
    Long destinoA = crearSobre("A");
    Long destinoB = crearSobre("B");
    crearMovimiento(INGRESO, "Ingreso", "100", origen);

    Resultado resultado = competir(
        () -> transferir(origen, destinoA, "40", "Transferencia A"),
        () -> transferir(origen, destinoB, "60", "Transferencia B"));

    comprobarEstado(resultado, 2, "0", Map.of(origen, CERO, destinoA, euros("40"), destinoB, euros("60")),
        List.of(apunte(origen, "INGRESO", "Ingreso", "100")),
        List.of(apunte(origen, "TRANSFERENCIA", "Transferencia A", "-40"),
            apunte(destinoA, "TRANSFERENCIA", "Transferencia A", "40"),
            apunte(origen, "TRANSFERENCIA", "Transferencia B", "-60"),
            apunte(destinoB, "TRANSFERENCIA", "Transferencia B", "60")));
  }

  @Test
  void asignacionMensualRecalculaLosFondosDespuesDeUnGastoManual() throws Exception {
    ingresos.crearIngreso(usuarioId, new IngresoRequest("Ingreso mensual", euros("100")));
    Long destino = sobres.crearSobre(usuarioId, new CrearSobreRequest("Ahorro", null, null, null,
        CERO, CERO, 2)).id();
    // Prepara un presupuesto pendiente para que la ejecución que compite sea la primera en asignar.
    assertThat(jdbc.sql("""
        UPDATE sobres SET presupuesto_mensual = 60 WHERE id = :sobre AND usuario_id = :usuario
        """).param("sobre", destino).param("usuario", usuarioId).update()).isOne();

    Resultado resultado = competir(
        () -> crearMovimiento(GASTO, "Gasto manual", "60", null),
        () -> asignaciones.procesarAsignacionesMensuales(usuarioId));

    var periodo = jdbc.sql("SELECT periodo_asignacion FROM sobres WHERE id = :sobre")
        .param("sobre", destino).query(String.class).single();
    assertThat(jdbc.sql("SELECT importe_asignado_periodo FROM sobres WHERE id = :sobre")
        .param("sobre", destino).query(BigDecimal.class).single()).isEqualByComparingTo("40.00");
    comprobarEstado(resultado, 2, "0", Map.of(destino, euros("40")),
        List.of(apunte(null, "INGRESO", "Ingreso mensual", "100"),
            apunte(null, "GASTO", "Gasto manual", "60")),
        List.of(apunte(destino, "ASIGNACION", "Asignación mensual " + periodo, "40")));
  }

  @Test
  void dosObligacionesDeGastosDistintasCompitenPorElMismoSaldo() throws Exception {
    ingresos.crearIngreso(usuarioId, new IngresoRequest("Ingreso mensual", euros("120")));
    crearMovimiento(GASTO, "Gasto inicial", "20", null);
    Long sobre = sobres.crearSobre(usuarioId, new CrearSobreRequest("Gastos", null, null, null,
        CERO, euros("120"), 2)).id();
    Long gastoA = gastosRecurrentes.crearGasto(usuarioId,
        new GastoRequest("Recurrente A", euros("60"), (short) 1, sobre)).id();
    Long gastoB = gastosRecurrentes.crearGasto(usuarioId,
        new GastoRequest("Recurrente B", euros("60"), (short) 1, sobre)).id();
    LocalDate periodo = YearMonth.now(RelojPruebas.MADRID).plusMonths(1).atDay(1);
    ejecucionesGastos.generarObligaciones(periodo);
    Long ejecucionA = ejecucionGastoRepository.findByGastoRecurrente_IdAndPeriodo(gastoA, periodo)
        .orElseThrow().getId();
    Long ejecucionB = ejecucionGastoRepository.findByGastoRecurrente_IdAndPeriodo(gastoB, periodo)
        .orElseThrow().getId();

    Resultado resultado = competir(
        () -> assertThat(intentoGasto.intentarEjecutar(ejecucionA, periodo)).isTrue(),
        () -> assertThat(intentoGasto.intentarEjecutar(ejecucionB, periodo)).isTrue());

    comprobarFaltaCobertura(resultado, "20");
    assertThat(ejecucionGastoRepository.findById(ejecucionA).orElseThrow().getEstado())
        .isEqualTo(EstadoGastoRecurrenteEjecucion.EJECUTADO);
    assertThat(ejecucionGastoRepository.findById(ejecucionB).orElseThrow().getEstado())
        .isEqualTo(EstadoGastoRecurrenteEjecucion.PENDIENTE);
    comprobarEstado(resultado, 1, "0", Map.of(sobre, euros("40")),
        List.of(apunte(null, "INGRESO", "Ingreso mensual", "120"),
            apunte(null, "GASTO", "Gasto inicial", "20"),
            apunte(sobre, "GASTO", "Recurrente A", "60")),
        List.of(apunte(sobre, "ASIGNACION", "Asignación mensual " + YearMonth.now(RelojPruebas.MADRID), "100")));
  }

  @Test
  void unaTransferenciaConcurrenteRespetaLaBajaDelSobre() throws Exception {
    Long origen = crearSobre("Origen");
    Long destino = crearSobre("Destino");
    crearMovimiento(INGRESO, "Ingreso", "100", origen);

    Resultado resultado = competir(
        () -> sobres.desactivarSobre(usuarioId, origen),
        () -> transferir(origen, destino, "60", "Transferencia"));

    comprobarConflicto(resultado.rechazoSegunda(), "Solo se pueden realizar transferencias entre sobres activos");
    assertThat(sobres.obtenerSobre(usuarioId, origen).activo()).isFalse();
    comprobarEstado(resultado, 1, "100", Map.of(origen, CERO, destino, CERO),
        List.of(apunte(origen, "INGRESO", "Ingreso", "100")),
        List.of(apunte(origen, "RETIRADA", "Devolución por desactivación del sobre: Origen", "-100")));
  }

  @Test
  void laBajaPuedeCancelarLaObligacionMientrasElIntentoEsperaPorElUsuario() throws Exception {
    ingresos.crearIngreso(usuarioId, new IngresoRequest("Ingreso mensual", euros("100")));
    Long origen = sobres.crearSobre(usuarioId, new CrearSobreRequest("Origen", null, null, null,
        euros("100"), euros("60"), 2)).id();
    Long gasto = gastosRecurrentes.crearGasto(usuarioId,
        new GastoRequest("Recurrente", euros("60"), (short) 1, origen)).id();
    LocalDate periodo = YearMonth.now(RelojPruebas.MADRID).plusMonths(1).atDay(1);
    ejecucionesGastos.generarObligaciones(periodo);
    Long ejecucion = ejecucionGastoRepository.findByGastoRecurrente_IdAndPeriodo(gasto, periodo)
        .orElseThrow().getId();

    Resultado resultado = competir(
        () -> bloqueoFinanciero.bloquear(usuarioId).orElseThrow(),
        () -> assertThat(intentoGasto.intentarEjecutar(ejecucion, periodo)).isFalse(),
        () -> sobres.desactivarSobre(usuarioId, origen));

    assertThat(resultado.segundaEsperoBloqueo()).isTrue();
    assertThat(ejecucionGastoRepository.findById(ejecucion).orElseThrow().getEstado())
        .isEqualTo(EstadoGastoRecurrenteEjecucion.CANCELADO);
    comprobarEstado(resultado, 2, "100", Map.of(origen, CERO),
        List.of(apunte(null, "INGRESO", "Ingreso mensual", "100")),
        List.of(apunte(origen, "ASIGNACION", "Asignación inicial: Origen", "100"),
            apunte(origen, "RETIRADA", "Devolución por desactivación del sobre: Origen", "-100")));
  }

  @Test
  void otroUsuarioPuedeConfirmarAunqueLaPrimeraTransaccionSigaAbierta() throws Exception {
    Long otroUsuario = crearUsuario();
    crearMovimiento(INGRESO, "Ingreso A", "100", null);
    movimientos.crearMovimiento(otroUsuario, solicitud(INGRESO, "Ingreso B", "100", null));

    Resultado resultado = competir(
        () -> crearMovimiento(GASTO, "Gasto A", "60", null),
        () -> movimientos.crearMovimiento(otroUsuario, solicitud(GASTO, "Gasto B", "70", null)));

    assertThat(resultado.segundaEsperoBloqueo()).isFalse();
    assertThat(presupuesto.consultarSaldoSinAsignar(otroUsuario)).isEqualByComparingTo("30.00");
    assertThat(movimientos.listarMovimientos(otroUsuario)).extracting(MovimientoResponse::concepto)
        .containsExactlyInAnyOrder("Ingreso B", "Gasto B");
    comprobarEstado(resultado, 2, "40", Map.of(),
        List.of(apunte(null, "INGRESO", "Ingreso A", "100"), apunte(null, "GASTO", "Gasto A", "60")),
        List.of());
  }

  @Test
  void elRollbackLiberaElBloqueoYDejaLosFondosDisponibles() throws Exception {
    crearMovimiento(INGRESO, "Ingreso", "100", null);

    Resultado resultado = competir(
        () -> crearMovimiento(GASTO, "Gasto revertido", "60", null),
        () -> crearMovimiento(GASTO, "Gasto confirmado", "70", null),
        () -> {
          throw new ResponseStatusException(HttpStatus.CONFLICT, "Rollback solicitado por la prueba");
        });

    assertThat(resultado.segundaEsperoBloqueo()).isTrue();
    assertThat(resultado.primeraConfirmada()).isFalse();
    comprobarConflicto(resultado.rechazoPrimera(), "Rollback solicitado por la prueba");
    assertThat(resultado.segundaConfirmada()).isTrue();
    comprobarEstado(resultado, 1, "30", Map.of(),
        List.of(apunte(null, "INGRESO", "Ingreso", "100"),
            apunte(null, "GASTO", "Gasto confirmado", "70")), List.of());
  }

  private Resultado competir(Runnable primeraOperacion, Runnable segundaOperacion) throws Exception {
    return competir(primeraOperacion, segundaOperacion, () -> {});
  }

  private Resultado competir(Runnable primeraOperacion, Runnable segundaOperacion,
      Runnable antesDeCerrarPrimera) throws Exception {
    var transaccion = new TransactionTemplate(gestorTransacciones);
    transaccion.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    transaccion.setTimeout(2 * LIMITE_SEGUNDOS);

    var primeraLista = new CompletableFuture<Integer>();
    var segundaIniciada = new CompletableFuture<Integer>();
    var liberarPrimera = new CountDownLatch(1);

    try (var ejecutor = new EjecutorConcurrente()) {
      var primera = ejecutor.submit(() -> confirmar(transaccion, () -> {
        try {
          int pid = pidPostgres();
          primeraOperacion.run();
          primeraLista.complete(pid);
          esperarConfirmacion(liberarPrimera);
          antesDeCerrarPrimera.run();
        } catch (RuntimeException | Error fallo) {
          primeraLista.completeExceptionally(fallo);
          throw fallo;
        }
      }));

      try {
        int pidPrimera = primeraLista.get(LIMITE_SEGUNDOS, SECONDS);
        var segunda = ejecutor.submit(() -> confirmar(transaccion, () -> {
          segundaIniciada.complete(pidPostgres());
          segundaOperacion.run();
        }));

        int pidSegunda = segundaIniciada.get(LIMITE_SEGUNDOS, SECONDS);
        assertThat(pidSegunda).as("sesión PostgreSQL de la segunda transacción").isNotEqualTo(pidPrimera);
        boolean segundaEsperoBloqueo = esperarSegundaOperacion(segunda, pidPrimera, pidSegunda);
        liberarPrimera.countDown();

        return new Resultado(primera.get(LIMITE_SEGUNDOS, SECONDS), segunda.get(LIMITE_SEGUNDOS, SECONDS),
            segundaEsperoBloqueo);
      } finally {
        liberarPrimera.countDown();
      }
    }
  }

  private RuntimeException confirmar(TransactionTemplate transaccion, Runnable operacion) {
    try {
      transaccion.executeWithoutResult(estado -> operacion.run());
      return null;
    } catch (CoberturaInsuficienteException ex) {
      return ex;
    } catch (ResponseStatusException ex) {
      if (ex.getStatusCode().equals(HttpStatus.CONFLICT)) {
        return ex;
      }
      throw ex;
    }
  }

  private int pidPostgres() {
    return jdbc.sql("SELECT pg_backend_pid()").query(Integer.class).single();
  }

  private void esperarConfirmacion(CountDownLatch liberarPrimera) {
    try {
      if (!liberarPrimera.await(2L * LIMITE_SEGUNDOS, SECONDS)) {
        throw new AssertionError("La primera transacción no recibió permiso para confirmar");
      }
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new AssertionError("Interrupción al esperar el cierre de la transacción", ex);
    }
  }

  private boolean esperarSegundaOperacion(Future<?> segunda, int pidPrimera, int pidSegunda)
      throws InterruptedException {
    long limite = System.nanoTime() + SECONDS.toNanos(LIMITE_SEGUNDOS);
    while (!segunda.isDone()) {
      // Si producción serializa las escrituras, se deja confirmar a quien retiene el bloqueo.
      boolean esperaBloqueo = jdbc.sql("SELECT :primera = ANY(pg_blocking_pids(:segunda))")
          .param("primera", pidPrimera).param("segunda", pidSegunda).query(Boolean.class).single();
      if (esperaBloqueo) {
        return true;
      }
      if (System.nanoTime() >= limite) {
        throw new AssertionError("La segunda transacción no terminó ni quedó bloqueada por la primera");
      }
      Thread.sleep(25);
    }
    return false;
  }

  private void comprobarEstado(Resultado resultado, int confirmaciones, String sinAsignar,
      Map<Long, BigDecimal> saldosSobres, List<Apunte> financieros, List<Apunte> presupuestarios) {
    var saldos = presupuesto.consultarSaldos(usuarioId);
    var filasFinancieras = jdbc.sql("""
        SELECT sobre_id, tipo, concepto, importe FROM movimientos WHERE usuario_id = :usuario
        """).param("usuario", usuarioId).query(Apunte.class).list();
    var filasPresupuestarias = jdbc.sql("""
        SELECT sobre_id, tipo, concepto, importe FROM movimientos_presupuesto WHERE usuario_id = :usuario
        """).param("usuario", usuarioId).query(Apunte.class).list();
    var transferenciasSinCuadrar = jdbc.sql("""
        SELECT operacion_id FROM movimientos_presupuesto
        WHERE usuario_id = :usuario AND tipo = 'TRANSFERENCIA'
        GROUP BY operacion_id
        HAVING COUNT(*) <> 2 OR SUM(importe) <> 0 OR COUNT(DISTINCT sobre_id) <> 2
        """).param("usuario", usuarioId).query(Long.class).list();

    assertAll(
        () -> assertThat(resultado.confirmaciones()).as("transacciones confirmadas").isEqualTo(confirmaciones),
        () -> assertThat(saldos.sinAsignar().setScale(2)).as("dinero sin asignar").isEqualTo(euros(sinAsignar)),
        () -> assertThat(saldos.saldosSobres()).as("saldos de los sobres")
            .allSatisfy((id, saldo) -> assertThat(saldo).as("saldo del sobre %s", id).isNotNegative()),
        () -> saldosSobres.forEach((id, saldo) -> assertThat(saldos.saldosSobres().get(id))
            .as("saldo definitivo del sobre %s", id).isEqualByComparingTo(saldo)),
        () -> assertThat(filasFinancieras).as("movimientos financieros confirmados")
            .containsExactlyInAnyOrderElementsOf(financieros),
        () -> assertThat(filasPresupuestarias).as("movimientos presupuestarios confirmados")
            .containsExactlyInAnyOrderElementsOf(presupuestarios),
        () -> assertThat(transferenciasSinCuadrar).as("transferencias con contrapartida incompleta").isEmpty());
  }

  private Long crearSobre(String nombre) {
    return sobres.crearSobre(usuarioId, new CrearSobreRequest(nombre, null, null, null, CERO, CERO, 2)).id();
  }

  private Long crearMovimiento(TipoMovimiento tipo, String concepto, String importe, Long sobreId) {
    return movimientos.crearMovimiento(usuarioId, solicitud(tipo, concepto, importe, sobreId)).id();
  }

  private MovimientoRequest solicitud(TipoMovimiento tipo, String concepto, String importe, Long sobreId) {
    return new MovimientoRequest(concepto, euros(importe), tipo, FECHA, sobreId, List.of());
  }

  private void transferir(Long origen, Long destino, String importe, String concepto) {
    presupuesto.transferir(usuarioId, new TransferirPresupuestoRequest(origen, destino, euros(importe), concepto));
  }

  private static Apunte apunte(Long sobreId, String tipo, String concepto, String importe) {
    return new Apunte(sobreId, tipo, concepto, euros(importe));
  }

  private static BigDecimal euros(String importe) {
    return new BigDecimal(importe).setScale(2);
  }

  private static void comprobarConflicto(RuntimeException rechazo, String motivo) {
    assertThat(rechazo).isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
      assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
      assertThat(ex.getReason()).isEqualTo(motivo);
    });
  }

  private static void comprobarFaltaCobertura(Resultado resultado, String pendiente) {
    assertThat(resultado.rechazoSegunda()).isInstanceOfSatisfying(CoberturaInsuficienteException.class, ex -> {
      assertThat(ex).hasMessage("No hay saldo suficiente para realizar este gasto.");
      assertThat(ex.getImportePendiente()).isEqualByComparingTo(pendiente);
    });
  }

  private record Apunte(Long sobreId, String tipo, String concepto, BigDecimal importe) {}

  private record Resultado(RuntimeException rechazoPrimera, RuntimeException rechazoSegunda,
      boolean segundaEsperoBloqueo) {
    boolean primeraConfirmada() {
      return rechazoPrimera == null;
    }

    boolean segundaConfirmada() {
      return rechazoSegunda == null;
    }

    int confirmaciones() {
      return (primeraConfirmada() ? 1 : 0) + (segundaConfirmada() ? 1 : 0);
    }
  }
}
