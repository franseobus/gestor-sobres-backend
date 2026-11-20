package com.example.demo.movimiento;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.demo.gasto.EstadoGastoRecurrenteEjecucion;
import com.example.demo.gasto.GastoRecurrenteEjecucion;
import com.example.demo.gasto.GastoRecurrenteEjecucionFalloService;
import com.example.demo.gasto.GastoRecurrenteEjecucionIntentoService;
import com.example.demo.gasto.GastoRecurrenteEjecucionRepository;
import com.example.demo.gasto.GastoRecurrenteEjecucionService;
import com.example.demo.gasto.GastoService;
import com.example.demo.gasto.dto.GastoRequest;
import com.example.demo.ingreso.EstadoIngresoRecurrenteEjecucion;
import com.example.demo.ingreso.IngresoRecurrenteEjecucion;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionFalloService;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionIntentoService;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionRepository;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionService;
import com.example.demo.ingreso.IngresoService;
import com.example.demo.ingreso.dto.IngresoRequest;
import com.example.demo.sobre.SobreService;
import com.example.demo.sobre.dto.CrearSobreRequest;
import com.example.demo.recurrente.MotivoFalloRecurrente;
import com.example.demo.support.IsolatedPostgres;
import com.example.demo.support.RelojPruebas;
import com.example.demo.usuario.UsuarioService;
import com.example.demo.usuario.dto.RegistroUsuarioRequest;

import jakarta.persistence.EntityManager;

@SpringBootTest
@IsolatedPostgres
class EstadoEjecucionRecurrenteTests {

  @Autowired private UsuarioService usuarios;
  @Autowired private IngresoService ingresos;
  @Autowired private SobreService sobres;
  @Autowired private GastoService gastos;
  @Autowired private IngresoRecurrenteEjecucionService ejecucionesIngreso;
  @Autowired private IngresoRecurrenteEjecucionRepository repositorioIngreso;
  @Autowired private IngresoRecurrenteEjecucionIntentoService intentoIngreso;
  @Autowired private IngresoRecurrenteEjecucionFalloService falloIngreso;
  @Autowired private GastoRecurrenteEjecucionService ejecucionesGasto;
  @Autowired private GastoRecurrenteEjecucionRepository repositorioGasto;
  @Autowired private GastoRecurrenteEjecucionIntentoService intentoGasto;
  @Autowired private GastoRecurrenteEjecucionFalloService falloGasto;
  @Autowired private PlatformTransactionManager transacciones;
  @Autowired private EntityManager entityManager;
  @Autowired private JdbcClient jdbc;

  private Long usuarioId;
  private Long ingresoId;
  private LocalDate periodo;

  @BeforeEach
  void prepararUsuario() {
    usuarioId = usuarios.registrarUsuario(new RegistroUsuarioRequest("Prueba de estado recurrente",
        UUID.randomUUID() + "@example.test", "contrasena-sintetica")).id();
    ingresoId = ingresos.crearIngreso(usuarioId, new IngresoRequest("Ingreso", new BigDecimal("100"))).id();
    periodo = YearMonth.now(RelojPruebas.MADRID).plusMonths(1).atDay(1);
  }

  @Test
  void unIngresoYaEjecutadoSeRevalidaAunqueElContextoLoTengaPendiente() {
    ejecucionesIngreso.generarObligaciones(periodo);
    Long id = repositorioIngreso.findByIngresoRecurrente_IdAndPeriodo(ingresoId, periodo).orElseThrow().getId();
    Supplier<Map<String, Object>> consultarFila = () -> jdbc.sql(
        "SELECT * FROM ingresos_recurrentes_ejecuciones WHERE id = :id").param("id", id).query().singleRow();

    var ejecutada = conContextoObsoleto(
        () -> {
          var obligacion = entityManager.find(IngresoRecurrenteEjecucion.class, id);
          return () -> assertThat(obligacion.getEstado()).isEqualTo(EstadoIngresoRecurrenteEjecucion.PENDIENTE);
        },
        () -> intentoIngreso.intentarEjecutar(id, periodo),
        consultarFila,
        () -> falloIngreso.registrarIntentoFallido(id, Instant.EPOCH),
        () -> intentoIngreso.intentarEjecutar(id, periodo.plusDays(1)));

    assertThat(consultarFila.get()).isEqualTo(ejecutada);
    assertThat(jdbc.sql("""
        SELECT fecha FROM movimientos WHERE ingreso_recurrente_id = :ingreso AND periodo_recurrente = :periodo
        """).param("ingreso", ingresoId).param("periodo", periodo).query(LocalDate.class).list())
        .containsExactly(periodo);
    assertThat(jdbc.sql("""
        SELECT resultado FROM ingresos_recurrentes_ejecuciones_intentos WHERE ejecucion_id = :id
        """).param("id", id).query(String.class).list()).containsExactly("EJECUTADO");
    assertThat(jdbc.sql("SELECT id FROM notificaciones WHERE ejecucion_ingreso_id = :id")
        .param("id", id).query(Long.class).list()).isEmpty();
  }

  @Test
  void unGastoYaEjecutadoSeRevalidaAunqueElContextoLoTengaPendiente() {
    Long sobreId = sobres.crearSobre(usuarioId, new CrearSobreRequest("Sobre", null, null, null,
        new BigDecimal("100"), new BigDecimal("60"), 2)).id();
    Long gastoId = gastos.crearGasto(usuarioId,
        new GastoRequest("Gasto recurrente", new BigDecimal("60"), (short) 1, sobreId)).id();
    ejecucionesGasto.generarObligaciones(periodo);
    Long id = repositorioGasto.findByGastoRecurrente_IdAndPeriodo(gastoId, periodo).orElseThrow().getId();
    Supplier<Map<String, Object>> consultarFila = () -> jdbc.sql(
        "SELECT * FROM gastos_recurrentes_ejecuciones WHERE id = :id").param("id", id).query().singleRow();

    var ejecutada = conContextoObsoleto(
        () -> {
          var obligacion = entityManager.find(GastoRecurrenteEjecucion.class, id);
          return () -> assertThat(obligacion.getEstado()).isEqualTo(EstadoGastoRecurrenteEjecucion.PENDIENTE);
        },
        () -> intentoGasto.intentarEjecutar(id, periodo),
        consultarFila,
        () -> falloGasto.registrarIntentoFallido(id, MotivoFalloRecurrente.GASTO_TECNICO, Instant.EPOCH),
        () -> intentoGasto.intentarEjecutar(id, periodo.plusDays(1)));

    assertThat(consultarFila.get()).isEqualTo(ejecutada);
    assertThat(jdbc.sql("""
        SELECT fecha FROM movimientos WHERE gasto_recurrente_id = :gasto AND periodo_recurrente = :periodo
        """).param("gasto", gastoId).param("periodo", periodo).query(LocalDate.class).list())
        .containsExactly(periodo);
    assertThat(jdbc.sql("""
        SELECT resultado FROM gastos_recurrentes_ejecuciones_intentos WHERE ejecucion_id = :id
        """).param("id", id).query(String.class).list()).containsExactly("EJECUTADO");
    assertThat(jdbc.sql("SELECT id FROM notificaciones WHERE ejecucion_gasto_id = :id")
        .param("id", id).query(Long.class).list()).isEmpty();
  }

  private Map<String, Object> conContextoObsoleto(Supplier<Runnable> cargarComprobacionPendiente,
      BooleanSupplier ejecutarEnOtraTransaccion, Supplier<Map<String, Object>> consultarFila,
      Runnable registrarFalloTardio, BooleanSupplier reintentar) {
    var externa = new TransactionTemplate(transacciones);
    var independiente = new TransactionTemplate(transacciones);
    independiente.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

    return externa.execute(estado -> {
      // Precarga la obligación en dos contextos distintos para probar las dos rutas de revalidación.
      var comprobarPendienteAntesDelReintento = cargarComprobacionPendiente.get();
      comprobarPendienteAntesDelReintento.run();
      var confirmada = independiente.execute(contextoFallo -> {
        var comprobarPendienteAntesDelFallo = cargarComprobacionPendiente.get();
        comprobarPendienteAntesDelFallo.run();
        Boolean primerIntento = independiente.execute(contextoExito -> ejecutarEnOtraTransaccion.getAsBoolean());
        assertThat(primerIntento).isTrue();
        comprobarPendienteAntesDelFallo.run();
        var fila = consultarFila.get();
        assertThat(fila).containsEntry("estado", "EJECUTADO").containsEntry("numero_intentos", 1);
        registrarFalloTardio.run();
        return fila;
      });
      assertThat(consultarFila.get()).isEqualTo(confirmada);
      comprobarPendienteAntesDelReintento.run();
      assertThat(reintentar.getAsBoolean()).isFalse();
      return confirmada;
    });
  }
}
