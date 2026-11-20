package com.example.demo.movimiento;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.demo.gasto.EstadoGastoRecurrenteEjecucion;
import com.example.demo.gasto.GastoRecurrenteEjecucion;
import com.example.demo.gasto.GastoRecurrenteEjecucionIntento;
import com.example.demo.gasto.GastoRecurrenteEjecucionIntentoRepository;
import com.example.demo.gasto.GastoRecurrenteEjecucionRepository;
import com.example.demo.gasto.GastoRecurrenteEjecucionService;
import com.example.demo.gasto.GastoRepository;
import com.example.demo.gasto.GastoService;
import com.example.demo.gasto.ResultadoGastoRecurrenteIntento;
import com.example.demo.gasto.dto.GastoRequest;
import com.example.demo.ingreso.IngresoService;
import com.example.demo.ingreso.dto.IngresoRequest;
import com.example.demo.movimiento.dto.MovimientoRequest;
import com.example.demo.presupuesto.MovimientoPresupuestoService;
import com.example.demo.presupuesto.dto.RetirarPresupuestoRequest;
import com.example.demo.sobre.SobreRepository;
import com.example.demo.sobre.SobreService;
import com.example.demo.sobre.dto.CrearSobreRequest;
import com.example.demo.support.EjecutorConcurrente;
import com.example.demo.support.IsolatedPostgres;
import com.example.demo.support.RelojPruebas;
import com.example.demo.usuario.UsuarioService;
import com.example.demo.usuario.dto.RegistroUsuarioRequest;

@SpringBootTest(properties = "spring.datasource.hikari.connection-init-sql=SET statement_timeout = '30s'")
@IsolatedPostgres
class CicloRecurrenteConcurrenteTests {

  private static final int LIMITE_SEGUNDOS = 15;

  @Autowired private UsuarioService usuarios;
  @Autowired private IngresoService ingresos;
  @Autowired private SobreService sobres;
  @Autowired private GastoService gastos;
  @Autowired private GastoRepository repositorioGastos;
  @Autowired private SobreRepository repositorioSobres;
  @Autowired private GastoRecurrenteEjecucionService ejecuciones;
  @Autowired private MovimientoService movimientos;
  @Autowired private MovimientoPresupuestoService presupuesto;
  @Autowired private PlatformTransactionManager transacciones;
  @Autowired private JdbcClient jdbc;

  @MockitoSpyBean private GastoRecurrenteEjecucionRepository repositorioEjecuciones;
  @MockitoSpyBean private GastoRecurrenteEjecucionIntentoRepository repositorioIntentos;

  @Test
  void unFalloEnElGastoRecurrenteRevierteElCargoYLaCoberturaYRegistraElFallo() throws Exception {
    Long usuario = crearUsuarioConIngreso();
    Long sobre = crearSobre(usuario, "40");
    // El alta completa los 20 pendientes. Restituye la necesidad de cobertura del intento de prueba.
    presupuesto.retirar(usuario, new RetirarPresupuestoRequest(
        sobre, new BigDecimal("20"), "Retirada de preparación"));
    Long gasto = crearGasto(usuario, sobre, "Recurrente concurrente", "60");
    LocalDate periodo = YearMonth.now(RelojPruebas.MADRID).minusMonths(1).atDay(1);
    jdbc.sql("UPDATE gastos_recurrentes SET fecha_creacion = CAST(:creacion AS timestamp) AT TIME ZONE 'Europe/Madrid', fecha_alta_negocio = CAST(:creacion AS date) WHERE id = :gasto")
        .param("creacion", periodo.minusDays(1)).param("gasto", gasto).update();
    Long obligacion = crearObligacionDePrueba(gasto, sobre, periodo);
    String error = "Fallo sintético al registrar el intento exitoso";
    String errorSeguro = "No se pudo ejecutar el gasto recurrente.";
    var finalizacion = new CompletableFuture<Integer>();

    doAnswer(invocacion -> {
      assertThat(jdbc.sql("""
          SELECT m.importe AS cargo, p.importe AS cobertura
          FROM movimientos m JOIN movimientos_presupuesto p ON p.movimiento_id = m.id
          WHERE m.gasto_recurrente_id = :gasto AND m.tipo = 'GASTO' AND p.tipo = 'ASIGNACION'
          """).param("gasto", gasto).query(CargoConCobertura.class).list())
          .containsExactly(new CargoConCobertura(new BigDecimal("60.00"), new BigDecimal("20.00")));
      TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
        @Override
        public void afterCompletion(int estado) {
          finalizacion.complete(estado);
        }
      });
      throw new IllegalStateException(error);
    }).when(repositorioIntentos).save(argThat((GastoRecurrenteEjecucionIntento intento) ->
        intento != null && intento.getEjecucion().getId().equals(obligacion)
            && intento.getResultado() == ResultadoGastoRecurrenteIntento.EJECUTADO));

    var primeraLista = new CompletableFuture<Integer>();
    var liberarPrimera = new CountDownLatch(1);
    try (var ejecutor = new EjecutorConcurrente()) {
      var primera = ejecutor.submit(() -> {
        var transaccion = new TransactionTemplate(transacciones);
        transaccion.setTimeout(2 * LIMITE_SEGUNDOS);
        try {
          transaccion.executeWithoutResult(estado -> {
            movimientos.crearMovimiento(usuario, new MovimientoRequest(
                "Gasto manual", new BigDecimal("20"), TipoMovimiento.GASTO, periodo, null, List.of()));
            primeraLista.complete(jdbc.sql("SELECT pg_backend_pid()").query(Integer.class).single());
            esperarLiberacion(liberarPrimera);
          });
        } catch (RuntimeException | Error fallo) {
          primeraLista.completeExceptionally(fallo);
          throw fallo;
        }
        return null;
      });

      try {
        int pid = primeraLista.get(LIMITE_SEGUNDOS, SECONDS);
        var segunda = ejecutor.submit(() -> ejecuciones.procesarEjecucionesPendientes(periodo));
        esperarBloqueo(segunda, pid);
        liberarPrimera.countDown();
        primera.get(LIMITE_SEGUNDOS, SECONDS);
        assertThat(segunda.get(LIMITE_SEGUNDOS, SECONDS)).isZero();
      } finally {
        liberarPrimera.countDown();
      }
    }

    assertThat(finalizacion.get(LIMITE_SEGUNDOS, SECONDS)).isEqualTo(TransactionSynchronization.STATUS_ROLLED_BACK);
    var ejecucion = repositorioEjecuciones.findById(obligacion).orElseThrow();
    assertThat(ejecucion.getEstado()).isEqualTo(EstadoGastoRecurrenteEjecucion.PENDIENTE);
    assertThat(ejecucion.getNumeroIntentos()).isEqualTo(1);
    assertThat(ejecucion.getMovimiento()).isNull();
    assertThat(ejecucion.getFechaEjecucion()).isNull();
    assertThat(ejecucion.getUltimoError()).isEqualTo(errorSeguro);

    var intentos = repositorioIntentos.findAllByEjecucion_IdOrderByFechaIntentoAscIdAsc(obligacion);
    assertThat(intentos).singleElement().satisfies(intento -> {
      assertThat(intento.getResultado()).isEqualTo(ResultadoGastoRecurrenteIntento.FALLIDO);
      assertThat(intento.getError()).isEqualTo(errorSeguro);
      assertThat(intento.getFechaIntento()).isEqualTo(ejecucion.getFechaUltimoIntento());
    });
    assertThat(jdbc.sql("""
        SELECT tipo, intento_gasto_id AS intento_id, mensaje FROM notificaciones
        WHERE usuario_id = :usuario AND ejecucion_gasto_id = :obligacion
        """).param("usuario", usuario).param("obligacion", obligacion).query(Aviso.class).list())
        .containsExactly(new Aviso("GASTO_RECURRENTE_FALLIDO", intentos.getFirst().getId(),
            "No se pudo ejecutar «Recurrente concurrente». " + errorSeguro));

    var saldos = presupuesto.consultarSaldos(usuario);
    assertThat(saldos.sinAsignar()).isEqualByComparingTo("40");
    assertThat(saldos.saldosSobres().get(sobre)).isEqualByComparingTo("40");
    assertThat(jdbc.sql("SELECT concepto FROM movimientos WHERE usuario_id = :usuario")
        .param("usuario", usuario).query(String.class).list()).containsExactlyInAnyOrder("Ingreso", "Gasto manual");
    assertThat(jdbc.sql("SELECT concepto FROM movimientos_presupuesto WHERE usuario_id = :usuario ORDER BY id")
        .param("usuario", usuario).query(String.class).list())
        .containsExactly("Asignación inicial: Sobre", "Asignación mensual " + YearMonth.now(RelojPruebas.MADRID),
            "Retirada de preparación");
  }

  @Test
  void elFalloDeUnUsuarioRevierteSusObligacionesYConservaLasDeOtroUsuario() {
    Long usuarioA = crearUsuarioConIngreso();
    Long usuarioB = crearUsuarioConIngreso();
    Long sobreA = crearSobre(usuarioA, "0");
    Long sobreB = crearSobre(usuarioB, "0");
    Long gastoA = crearGasto(usuarioA, sobreA, "Gasto del primer usuario", "30");
    Long primerGastoB = crearGasto(usuarioB, sobreB, "Primer gasto del segundo usuario", "30");
    Long ultimoGastoB = crearGasto(usuarioB, sobreB, "Segundo gasto del segundo usuario", "30");
    LocalDate periodo = YearMonth.now(RelojPruebas.MADRID).plusMonths(1).atDay(1);
    String error = "Fallo sintético al generar la segunda obligación del mismo usuario";

    doAnswer(invocacion -> {
      assertThat(jdbc.sql("""
          SELECT estado FROM gastos_recurrentes_ejecuciones
          WHERE gasto_recurrente_id = :gasto AND periodo = :periodo
          """).param("gasto", primerGastoB).param("periodo", periodo).query(String.class).list())
          .containsExactly("PENDIENTE");
      throw new IllegalStateException(error);
    }).when(repositorioEjecuciones).save(argThat((GastoRecurrenteEjecucion obligacion) -> obligacion != null
        && ultimoGastoB.equals(obligacion.getGastoRecurrente().getId()) && periodo.equals(obligacion.getPeriodo())));

    assertThatThrownBy(() -> ejecuciones.generarObligaciones(periodo))
        .isInstanceOf(IllegalStateException.class).hasMessage(error);
    assertThat(repositorioEjecuciones.findByGastoRecurrente_IdAndPeriodo(gastoA, periodo)).isPresent();
    assertThat(repositorioEjecuciones.findByGastoRecurrente_IdAndPeriodo(primerGastoB, periodo)).isEmpty();
    assertThat(repositorioEjecuciones.findByGastoRecurrente_IdAndPeriodo(ultimoGastoB, periodo)).isEmpty();
  }

  private Long crearUsuarioConIngreso() {
    Long usuario = usuarios.registrarUsuario(new RegistroUsuarioRequest("Prueba de ciclo recurrente",
        UUID.randomUUID() + "@example.test", "contrasena-sintetica")).id();
    ingresos.crearIngreso(usuario, new IngresoRequest("Ingreso", new BigDecimal("100")));
    return usuario;
  }

  private Long crearSobre(Long usuario, String asignacion) {
    return sobres.crearSobre(usuario, new CrearSobreRequest("Sobre", null, null, null,
        new BigDecimal(asignacion), new BigDecimal("60"), 2)).id();
  }

  private Long crearGasto(Long usuario, Long sobre, String nombre, String importe) {
    return gastos.crearGasto(usuario, new GastoRequest(nombre, new BigDecimal(importe), (short) 1, sobre)).id();
  }

  private Long crearObligacionDePrueba(Long gasto, Long sobre, LocalDate periodo) {
    var recurrente = repositorioGastos.findById(gasto).orElseThrow();
    var obligacion = new GastoRecurrenteEjecucion();
    obligacion.setGastoRecurrente(recurrente);
    obligacion.setSobre(repositorioSobres.findById(sobre).orElseThrow());
    obligacion.setNombre(recurrente.getNombre());
    obligacion.setImporte(recurrente.getImporte());
    obligacion.setPeriodo(periodo);
    obligacion.setFechaProgramada(periodo);
    return repositorioEjecuciones.save(obligacion).getId();
  }

  private static void esperarLiberacion(CountDownLatch liberarPrimera) {
    try {
      assertThat(liberarPrimera.await(2L * LIMITE_SEGUNDOS, SECONDS))
          .as("permiso para confirmar el gasto manual").isTrue();
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new AssertionError("La transacción del gasto manual fue interrumpida", ex);
    }
  }

  private void esperarBloqueo(Future<?> segunda, int pidPrimera) throws Exception {
    long limite = System.nanoTime() + SECONDS.toNanos(LIMITE_SEGUNDOS);
    while (!segunda.isDone() && System.nanoTime() < limite) {
      boolean bloqueada = jdbc.sql("""
          SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE :pid = ANY(pg_blocking_pids(pid)))
          """).param("pid", pidPrimera).query(Boolean.class).single();
      if (bloqueada) {
        return;
      }
      Thread.sleep(25);
    }
    if (segunda.isDone()) {
      segunda.get(LIMITE_SEGUNDOS, SECONDS);
    }
    throw new AssertionError("PostgreSQL no observó a la ejecución recurrente esperar al gasto manual");
  }

  private record CargoConCobertura(BigDecimal cargo, BigDecimal cobertura) {}
  private record Aviso(String tipo, Long intentoId, String mensaje) {}
}
