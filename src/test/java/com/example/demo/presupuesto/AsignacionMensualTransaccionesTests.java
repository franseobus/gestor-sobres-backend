package com.example.demo.presupuesto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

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
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.example.demo.ingreso.IngresoRecurrenteEjecucionService;
import com.example.demo.ingreso.IngresoService;
import com.example.demo.ingreso.dto.IngresoRequest;
import com.example.demo.ingreso.dto.IngresoResponse;
import com.example.demo.presupuesto.MovimientoPresupuestoService.SaldosPresupuesto;
import com.example.demo.seguridad.JwtService;
import com.example.demo.sobre.SobreService;
import com.example.demo.sobre.dto.CrearSobreRequest;
import com.example.demo.support.IsolatedPostgres;
import com.example.demo.support.RelojPruebas;
import com.example.demo.usuario.UsuarioService;
import com.example.demo.usuario.dto.RegistroUsuarioRequest;

import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@IsolatedPostgres
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class AsignacionMensualTransaccionesTests {

  private static final String FALLO_SINTETICO = "Fallo sintético al guardar la segunda asignación automática";

  @Autowired private UsuarioService usuarios;
  @Autowired private JwtService jwt;
  @Autowired private SobreService sobres;
  @Autowired private IngresoService ingresos;
  @Autowired private IngresoRecurrenteEjecucionService ejecuciones;
  @Autowired private AsignacionMensualService asignaciones;
  @Autowired private MovimientoPresupuestoService presupuesto;
  @Autowired private JdbcClient jdbc;
  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper json;

  @MockitoSpyBean private MovimientoPresupuestoRepository movimientosPresupuesto;

  private Long usuarioId;
  private YearMonth periodo;
  private String autorizacion;

  @BeforeEach
  void registrarUsuarioSinteticoConPrevisionSinAbono() {
    periodo = YearMonth.now(RelojPruebas.MADRID);
    String email = "transacciones-asignacion-" + UUID.randomUUID() + "@example.test";
    usuarioId = usuarios.registrarUsuario(new RegistroUsuarioRequest(
        "Prueba de asignaciones transaccionales", email, "contrasena-sintetica")).id();
    autorizacion = "Bearer " + jwt.generarToken(usuarioId, email);
    // La previsión permite crear los sobres sin que su alta tenga fondos para asignar.
    assertThat(jdbc.sql("""
        INSERT INTO ingresos_recurrentes (usuario_id, nombre, importe, dia_mes, activo, fecha_creacion, fecha_alta_negocio)
        VALUES (:usuario, 'Previsión futura', 1000, 1, true, CAST(:creacion AS timestamp) AT TIME ZONE 'Europe/Madrid', CAST(:creacion AS date))
        """).param("usuario", usuarioId).param("creacion", periodo.plusMonths(1).atDay(1).atStartOfDay())
        .update()).isOne();
  }

  @Test
  void unFalloDespuesDeLaAsignacionInicialRevierteElAltaYTodosLosApuntes() {
    sobres.crearSobre(usuarioId, sobre("Sobre prioritario", "40", "0", 1));
    assertThat(jdbc.sql("""
        INSERT INTO movimientos (usuario_id, tipo, concepto, importe, fecha)
        VALUES (:usuario, 'INGRESO', 'Fondos disponibles', 100, :fecha)
        """).param("usuario", usuarioId).param("fecha", periodo.atDay(1)).update()).isOne();
    var antes = leerEstado();
    assertThat(antes.saldos().sinAsignar()).isEqualByComparingTo("100");
    assertThat(leerAsignaciones()).isEmpty();

    var terminacion = fallarAlAsignarEn("Sobre nuevo", "40", () -> {
      assertThat(leerSobres()).hasSize(2).anySatisfy(fila -> assertThat(fila).containsEntry("nombre", "Sobre nuevo"));
      assertThat(leerAsignaciones()).containsExactly(
          new Asignacion("Sobre nuevo", "Asignación inicial: Sobre nuevo", euros("20")),
          mensual("Sobre prioritario", "40"));
    });

    assertThatThrownBy(() -> sobres.crearSobre(usuarioId, sobre("Sobre nuevo", "60", "20", 2)))
        .isInstanceOf(RuntimeException.class).hasMessageContaining(FALLO_SINTETICO);

    assertThat(terminacion.get()).isEqualTo(TransactionSynchronization.STATUS_ROLLED_BACK);
    assertThat(leerEstado()).isEqualTo(antes);
  }

  @Test
  void unFalloEnElRecalculoPosteriorConservaElAbonoYEl201YPermiteCompletarLasAsignaciones() throws Exception {
    Long prioritario = sobres.crearSobre(usuarioId, sobre("Sobre prioritario", "40", "0", 1)).id();
    Long segundo = sobres.crearSobre(usuarioId, sobre("Segundo sobre", "60", "0", 2)).id();
    var antes = leerEstado();
    assertThat(antes.financieros()).isEmpty();
    assertThat(antes.presupuestarios()).isEmpty();
    assertThat(antes.saldos().sinAsignar()).isZero();

    var terminacion = fallarAlAsignarEn("Segundo sobre", "60", () -> {
      assertThat(leerAsignaciones()).containsExactly(mensual("Sobre prioritario", "40"));
      assertThat(leerMovimientos()).singleElement().satisfies(fila ->
          assertThat(fila).containsEntry("tipo", "INGRESO").containsEntry("importe", euros("100")));
    });

    var respuesta = mvc.perform(post("/api/ingresos-recurrentes")
            .header(HttpHeaders.AUTHORIZATION, autorizacion)
            .contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsBytes(new IngresoRequest("Ingreso mensual", euros("100")))))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.id").isNumber())
        .andReturn().getResponse();
    var dto = json.readValue(respuesta.getContentAsByteArray(), IngresoResponse.class);
    assertThat(dto.nombre()).isEqualTo("Ingreso mensual");
    assertThat(dto.importe()).isEqualByComparingTo("100");
    assertThat(dto.diaMes()).isEqualTo((short) 1);
    assertThat(dto.activo()).isTrue();
    assertThat(dto.fechaCreacion()).isNotNull();
    assertThat(dto).isEqualTo(ingresos.obtenerIngreso(usuarioId, dto.id()));

    assertThat(terminacion.get()).isEqualTo(TransactionSynchronization.STATUS_ROLLED_BACK);
    assertThat(filas("SELECT * FROM ingresos_recurrentes WHERE usuario_id = :usuario ORDER BY id"))
        .hasSize(2).anySatisfy(fila -> assertThat(fila)
            .containsEntry("id", dto.id()).containsEntry("nombre", "Ingreso mensual").containsEntry("activo", true));
    var sinRecalculo = leerEstado();
    assertThat(sinRecalculo.sobres()).isEqualTo(antes.sobres());
    assertThat(sinRecalculo.presupuestarios()).isEqualTo(antes.presupuestarios());
    assertThat(sinRecalculo.saldos().saldosSobres()).isEqualTo(antes.saldos().saldosSobres());
    assertThat(sinRecalculo.saldos().sinAsignar()).isEqualByComparingTo("100");
    assertThat(sinRecalculo.financieros()).singleElement().satisfies(fila -> assertThat(fila)
        .containsEntry("ingreso_recurrente_id", dto.id()).containsEntry("tipo", "INGRESO")
        .containsEntry("importe", euros("100")).containsEntry("sobre_id", null));

    var obligacion = jdbc.sql("""
        SELECT id, estado, movimiento_id, numero_intentos FROM ingresos_recurrentes_ejecuciones
        WHERE ingreso_recurrente_id = :ingreso
        """).param("ingreso", dto.id()).query().singleRow();
    assertThat(obligacion).containsEntry("estado", "EJECUTADO").containsEntry("numero_intentos", 1)
        .containsEntry("movimiento_id", sinRecalculo.financieros().getFirst().get("id"));
    assertThat(ejecuciones.procesarEjecucionInicial((Long) obligacion.get("id"), periodo.atDay(1))).isFalse();

    asignaciones.procesarAsignacionesMensuales(usuarioId);
    asignaciones.procesarAsignacionesMensuales(usuarioId);

    var completado = leerEstado();
    assertThat(completado.financieros()).isEqualTo(sinRecalculo.financieros());
    assertThat(completado.saldos().sinAsignar()).isZero();
    assertThat(completado.saldos().saldosSobres()).containsOnlyKeys(prioritario, segundo);
    assertThat(completado.saldos().saldosSobres().get(prioritario)).isEqualByComparingTo("40");
    assertThat(completado.saldos().saldosSobres().get(segundo)).isEqualByComparingTo("60");
    assertThat(leerAsignaciones()).containsExactly(mensual("Sobre prioritario", "40"), mensual("Segundo sobre", "60"));
  }

  private AtomicInteger fallarAlAsignarEn(String sobre, String importe, Runnable comprobarEscrituras) {
    var terminacion = new AtomicInteger(-1);
    doAnswer(invocacion -> {
      comprobarEscrituras.run();
      TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
        @Override
        public void afterCompletion(int estado) {
          terminacion.set(estado);
        }
      });
      throw new IllegalStateException(FALLO_SINTETICO);
    }).when(movimientosPresupuesto).save(argThat((MovimientoPresupuesto movimiento) ->
        terminacion.get() == -1 && movimiento != null && usuarioId.equals(movimiento.getUsuario().getId())
            && movimiento.getTipo() == TipoMovimientoPresupuesto.ASIGNACION
            && ("Asignación mensual " + periodo).equals(movimiento.getConcepto())
            && sobre.equals(movimiento.getSobre().getNombre())
            && movimiento.getImporte().compareTo(euros(importe)) == 0));
    return terminacion;
  }

  private Estado leerEstado() {
    return new Estado(leerSobres(), leerMovimientos(),
        filas("SELECT * FROM movimientos_presupuesto WHERE usuario_id = :usuario ORDER BY id"),
        presupuesto.consultarSaldos(usuarioId));
  }

  private List<Map<String, Object>> leerSobres() {
    return filas("SELECT * FROM sobres WHERE usuario_id = :usuario ORDER BY id");
  }

  private List<Map<String, Object>> leerMovimientos() {
    return filas("SELECT * FROM movimientos WHERE usuario_id = :usuario ORDER BY id");
  }

  private List<Map<String, Object>> filas(String consulta) {
    return jdbc.sql(consulta).param("usuario", usuarioId).query().listOfRows();
  }

  private List<Asignacion> leerAsignaciones() {
    return jdbc.sql("""
        SELECT s.nombre AS sobre, mp.concepto, mp.importe
        FROM movimientos_presupuesto mp JOIN sobres s ON s.id = mp.sobre_id
        WHERE mp.usuario_id = :usuario AND mp.tipo = 'ASIGNACION' ORDER BY mp.id
        """).param("usuario", usuarioId).query(Asignacion.class).list();
  }

  private Asignacion mensual(String sobre, String importe) {
    return new Asignacion(sobre, "Asignación mensual " + periodo, euros(importe));
  }

  private static CrearSobreRequest sobre(String nombre, String presupuesto, String inicial, int prioridad) {
    return new CrearSobreRequest(nombre, null, null, null, euros(inicial), euros(presupuesto), prioridad);
  }

  private static BigDecimal euros(String importe) {
    return new BigDecimal(importe).setScale(2);
  }

  private record Asignacion(String sobre, String concepto, BigDecimal importe) {}

  private record Estado(
      List<Map<String, Object>> sobres,
      List<Map<String, Object>> financieros,
      List<Map<String, Object>> presupuestarios,
      SaldosPresupuesto saldos) {}
}
