package com.example.demo.sobre;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import com.example.demo.gasto.GastoRecurrenteEjecucionIntentoService;
import com.example.demo.gasto.GastoRecurrenteEjecucionService;
import com.example.demo.gasto.GastoService;
import com.example.demo.gasto.dto.GastoRequest;
import com.example.demo.ingreso.IngresoService;
import com.example.demo.ingreso.dto.IngresoRequest;
import com.example.demo.movimiento.MovimientoService;
import com.example.demo.movimiento.TipoMovimiento;
import com.example.demo.movimiento.dto.MovimientoRequest;
import com.example.demo.presupuesto.MovimientoPresupuestoService;
import com.example.demo.seguridad.JwtService;
import com.example.demo.sobre.dto.CrearSobreRequest;
import com.example.demo.support.IsolatedPostgres;
import com.example.demo.support.RelojPruebas;
import com.example.demo.usuario.UsuarioService;
import com.example.demo.usuario.dto.RegistroUsuarioRequest;

@SpringBootTest
@IsolatedPostgres
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class BajaSobreTests {

  private static final String RUTA = "/api/sobres/{id}";
  private static final Long ID_INEXISTENTE = Long.MAX_VALUE;
  private static final LocalDate FECHA = LocalDate.of(2026, 1, 15);

  @Autowired private SobreService sobres;
  @Autowired private GastoService gastos;
  @Autowired private IngresoService ingresos;
  @Autowired private MovimientoService movimientos;
  @Autowired private MovimientoPresupuestoService presupuesto;
  @Autowired private GastoRecurrenteEjecucionService ejecuciones;
  @Autowired private GastoRecurrenteEjecucionIntentoService intentoGasto;
  @Autowired private UsuarioService usuarios;
  @Autowired private JwtService jwt;
  @Autowired private JdbcClient jdbc;
  @Autowired private MockMvc mvc;

  private UsuarioPrueba titular;

  @BeforeEach
  void registrarTitular() {
    titular = registrarUsuario();
  }

  @Test
  void devuelveElSaldoRealYConservaElHistorialAlDarDeBajaUnSobreConRecurrencias() {
    ingresos.crearIngreso(titular.id(), new IngresoRequest("Ingreso mensual", new BigDecimal("100")));
    Long sobreId = crearSobre(titular, "80", "60");
    Long gastoId = crearGastoRecurrente(sobreId, "Primer gasto recurrente");
    Long segundoGastoId = crearGastoRecurrente(sobreId, "Segundo gasto recurrente");
    LocalDate primerPeriodo = YearMonth.now(RelojPruebas.MADRID).plusMonths(1).atDay(1);
    LocalDate segundoPeriodo = primerPeriodo.plusMonths(1);
    ejecuciones.generarObligaciones(segundoPeriodo);
    Long ejecutada = idObligacion(gastoId, primerPeriodo);
    Long pendienteDelSegundoPeriodo = idObligacion(gastoId, segundoPeriodo);
    Long pendienteDelSegundoGasto = idObligacion(segundoGastoId, segundoPeriodo);
    assertThat(intentoGasto.intentarEjecutar(ejecutada, primerPeriodo)).isTrue();

    var pendientes = jdbc.sql("""
        SELECT id FROM gastos_recurrentes_ejecuciones
        WHERE gasto_recurrente_id IN (:gasto, :segundoGasto) AND estado = 'PENDIENTE'
        """).param("gasto", gastoId).param("segundoGasto", segundoGastoId).query(Long.class).list();
    assertThat(pendientes).contains(pendienteDelSegundoPeriodo, pendienteDelSegundoGasto);
    var obligacionEjecutada = leerObligacion(ejecutada);
    assertThat(obligacionEjecutada).containsEntry("estado", "EJECUTADO");
    assertThat(obligacionEjecutada.get("movimiento_id")).isNotNull();
    var intentosEjecutados = leerIntentos(ejecutada);
    assertThat(intentosEjecutados).singleElement().satisfies(fila ->
        assertThat(fila).containsEntry("resultado", "EJECUTADO"));
    var historial = leerHistorial(titular);
    assertThat(gastoActivo(gastoId)).isTrue();
    assertThat(gastoActivo(segundoGastoId)).isTrue();
    comprobarSaldos(sobreId, "50", "20", "70");

    var baja = sobres.desactivarSobre(titular.id(), sobreId);

    assertThat(baja.activo()).isFalse();
    assertThat(baja.presupuestoMensual()).isEqualByComparingTo("60");
    assertThat(sobres.obtenerSobre(titular.id(), sobreId)).isEqualTo(baja);
    comprobarSaldos(sobreId, "0", "70", "70");
    assertThat(gastoActivo(gastoId)).isFalse();
    assertThat(gastoActivo(segundoGastoId)).isFalse();
    assertThat(leerObligacion(ejecutada)).isEqualTo(obligacionEjecutada);
    assertThat(leerIntentos(ejecutada)).isEqualTo(intentosEjecutados);
    assertThat(pendientes).allSatisfy(id -> {
      var cancelada = leerObligacion(id);
      assertThat(cancelada).containsEntry("estado", "CANCELADO");
      assertThat(cancelada.get("fecha_cancelacion")).isNotNull();
      assertThat(cancelada.get("movimiento_id")).isNull();
    });

    var despues = leerHistorial(titular);
    assertThat(despues.financiero()).isEqualTo(historial.financiero());
    assertThat(despues.presupuestario()).hasSize(historial.presupuestario().size() + 1);
    assertThat(despues.presupuestario().subList(0, historial.presupuestario().size()))
        .containsExactlyElementsOf(historial.presupuestario());
    assertThat(despues.presupuestario().getLast())
        .containsEntry("sobre_id", sobreId)
        .containsEntry("tipo", "RETIRADA")
        .containsEntry("importe", new BigDecimal("-50.00"))
        .containsEntry("concepto", "Devolución por desactivación del sobre: Sobre")
        .containsEntry("movimiento_id", null);
  }

  @Test
  void daDeBajaUnSobreConSaldoCeroSinRegistrarUnaRetirada() {
    Long sobreId = crearSobre(titular, "0", "0");
    ingresarEnSobre(sobreId, "100");
    movimientos.crearMovimiento(titular.id(), new MovimientoRequest(
        "Gasto manual", new BigDecimal("100"), TipoMovimiento.GASTO, FECHA, sobreId, List.of()));
    var historial = leerHistorial(titular);
    comprobarSaldos(sobreId, "0", "0", "0");

    assertThat(sobres.desactivarSobre(titular.id(), sobreId).activo()).isFalse();

    assertThat(sobres.obtenerSobre(titular.id(), sobreId).activo()).isFalse();
    assertThat(leerHistorial(titular)).isEqualTo(historial);
    comprobarSaldos(sobreId, "0", "0", "0");
  }

  @Test
  void repetirLaBajaNoDuplicaLaRetiradaNiCambiaElEstadoConfirmado() {
    Long sobreId = crearSobre(titular, "0", "0");
    ingresarEnSobre(sobreId, "40");
    var baja = sobres.desactivarSobre(titular.id(), sobreId);
    var historial = leerHistorial(titular);
    assertThat(historial.presupuestario()).singleElement().satisfies(fila ->
        assertThat(fila).containsEntry("tipo", "RETIRADA"));

    assertThatThrownBy(() -> sobres.desactivarSobre(titular.id(), sobreId))
        .isInstanceOf(IllegalArgumentException.class).hasMessage("El sobre ya está desactivado");

    assertThat(sobres.obtenerSobre(titular.id(), sobreId)).isEqualTo(baja);
    assertThat(leerHistorial(titular)).isEqualTo(historial);
    comprobarSaldos(sobreId, "0", "40", "40");
  }

  @Test
  void editarUnSobreDadoDeBajaNoLoReactiva() throws Exception {
    Long sobreId = crearSobre(titular, "0", "0");
    sobres.desactivarSobre(titular.id(), sobreId);

    mvc.perform(put(RUTA, sobreId).header(HttpHeaders.AUTHORIZATION, titular.autorizacion())
            .contentType(MediaType.APPLICATION_JSON).content("""
                {"nombre":"Archivado","prioridad":2}
                """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.activo").value(false))
        .andExpect(jsonPath("$.nombre").value("Archivado"));

    assertThat(sobres.obtenerSobre(titular.id(), sobreId).activo()).isFalse();
  }

  @Test
  void laBajaInternaRechazaIgualUnSobreAjenoYUnoInexistente() {
    Long sobreId = crearSobre(titular, "0", "0");
    ingresarEnSobre(sobreId, "40");
    var otroUsuario = registrarUsuario();
    var historialTitular = leerHistorial(titular);
    var historialAjeno = leerHistorial(otroUsuario);

    for (Long id : List.of(sobreId, ID_INEXISTENTE)) {
      assertThatThrownBy(() -> sobres.desactivarSobre(otroUsuario.id(), id))
          .isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
            assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(ex.getReason()).isEqualTo("Sobre no encontrado");
          });
    }

    assertThat(sobres.obtenerSobre(titular.id(), sobreId).activo()).isTrue();
    assertThat(leerHistorial(titular)).isEqualTo(historialTitular);
    assertThat(leerHistorial(otroUsuario)).isEqualTo(historialAjeno);
    comprobarSaldos(sobreId, "40", "0", "40");
  }

  @Test
  void revierteTodaLaBajaSiPostgresRechazaRegistrarLaRetirada() {
    ingresos.crearIngreso(titular.id(), new IngresoRequest("Ingreso mensual", new BigDecimal("100")));
    Long sobreId = crearSobre(titular, "0", "60");
    Long gastoId = crearGastoRecurrente(sobreId, "Gasto recurrente");
    LocalDate periodo = YearMonth.now(RelojPruebas.MADRID).plusMonths(1).atDay(1);
    ejecuciones.generarObligaciones(periodo);
    Long pendiente = idObligacion(gastoId, periodo);
    // Dos ingresos válidos superan juntos la precisión de una única retirada NUMERIC(12,2).
    ingresarEnSobre(sobreId, "6000000000.00");
    ingresarEnSobre(sobreId, "6000000000.00");
    var sobre = sobres.obtenerSobre(titular.id(), sobreId);
    assertThat(leerObligacion(pendiente)).containsEntry("estado", "PENDIENTE");
    var obligaciones = leerObligacionesDelGasto(gastoId);
    assertThat(gastoActivo(gastoId)).isTrue();
    var historial = leerHistorial(titular);
    // El primer ingreso manual también activa la asignación mensual de 60.
    comprobarSaldos(sobreId, "12000000060", "40", "12000000100");

    assertThatThrownBy(() -> sobres.desactivarSobre(titular.id(), sobreId))
        .rootCause().isInstanceOfSatisfying(SQLException.class, ex ->
            assertThat(ex.getSQLState()).isEqualTo("22003"));

    assertThat(sobres.obtenerSobre(titular.id(), sobreId)).isEqualTo(sobre);
    assertThat(gastoActivo(gastoId)).isTrue();
    assertThat(leerObligacionesDelGasto(gastoId)).isEqualTo(obligaciones);
    assertThat(leerHistorial(titular)).isEqualTo(historial);
    comprobarSaldos(sobreId, "12000000060", "40", "12000000100");
  }

  @Test
  void deleteDelTitularDevuelve204SinCuerpoYConfirmaLaBaja() throws Exception {
    Long sobreId = crearSobre(titular, "0", "0");
    ingresarEnSobre(sobreId, "40");

    mvc.perform(delete(RUTA, sobreId).header(HttpHeaders.AUTHORIZATION, titular.autorizacion()))
        .andExpect(status().isNoContent())
        .andExpect(content().string(""));

    assertThat(sobres.obtenerSobre(titular.id(), sobreId).activo()).isFalse();
    comprobarSaldos(sobreId, "0", "40", "40");
  }

  @Test
  void repetirDeleteDevuelve409SinDuplicarEfectosFinancieros() throws Exception {
    Long sobreId = crearSobre(titular, "0", "0");
    ingresarEnSobre(sobreId, "40");
    var anterior = leerHistorial(titular);

    mvc.perform(delete(RUTA, sobreId).header(HttpHeaders.AUTHORIZATION, titular.autorizacion()))
        .andExpect(status().isNoContent());

    var sobreDesactivado = sobres.obtenerSobre(titular.id(), sobreId);
    var confirmado = leerHistorial(titular);
    assertThat(sobreDesactivado.activo()).isFalse();
    assertThat(confirmado.financiero()).isEqualTo(anterior.financiero());
    assertThat(confirmado.presupuestario()).singleElement().satisfies(fila -> assertThat(fila)
        .containsEntry("tipo", "RETIRADA")
        .containsEntry("sobre_id", sobreId)
        .containsEntry("importe", new BigDecimal("-40.00")));
    comprobarSaldos(sobreId, "0", "40", "40");

    mvc.perform(delete(RUTA, sobreId).header(HttpHeaders.AUTHORIZATION, titular.autorizacion()))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error").value("El sobre ya está desactivado"));

    assertThat(sobres.obtenerSobre(titular.id(), sobreId)).isEqualTo(sobreDesactivado);
    assertThat(leerHistorial(titular)).isEqualTo(confirmado);
    comprobarSaldos(sobreId, "0", "40", "40");
  }

  @Test
  void deleteDeUnSobreAjenoDevuelve404YSuTitularConservaLosFondos() throws Exception {
    Long sobreId = crearSobre(titular, "0", "0");
    ingresarEnSobre(sobreId, "40");
    var otroUsuario = registrarUsuario();
    var historial = leerHistorial(titular);

    mvc.perform(delete(RUTA, sobreId).header(HttpHeaders.AUTHORIZATION, otroUsuario.autorizacion()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.status").value(404))
        .andExpect(jsonPath("$.message").value("Sobre no encontrado"));

    assertThat(sobres.obtenerSobre(titular.id(), sobreId).activo()).isTrue();
    assertThat(leerHistorial(titular)).isEqualTo(historial);
    comprobarSaldos(sobreId, "40", "0", "40");
  }

  @Test
  void deleteDeUnSobreInexistenteDevuelve404() throws Exception {
    mvc.perform(delete(RUTA, ID_INEXISTENTE).header(HttpHeaders.AUTHORIZATION, titular.autorizacion()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.status").value(404))
        .andExpect(jsonPath("$.message").value("Sobre no encontrado"));
  }

  @Test
  void deleteSinAutenticacionDevuelve401YNoCambiaElSobre() throws Exception {
    Long sobreId = crearSobre(titular, "0", "0");
    ingresarEnSobre(sobreId, "40");
    var historial = leerHistorial(titular);

    mvc.perform(delete(RUTA, sobreId))
        .andExpect(status().isUnauthorized())
        .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, matchesPattern("Bearer(?: .*)?")));

    assertThat(sobres.obtenerSobre(titular.id(), sobreId).activo()).isTrue();
    assertThat(leerHistorial(titular)).isEqualTo(historial);
    comprobarSaldos(sobreId, "40", "0", "40");
  }

  private UsuarioPrueba registrarUsuario() {
    String email = "baja-sobre-" + UUID.randomUUID() + "@example.test";
    Long id = usuarios.registrarUsuario(new RegistroUsuarioRequest(
        "Prueba de baja de sobres", email, "contrasena-sintetica")).id();
    return new UsuarioPrueba(id, "Bearer " + jwt.generarToken(id, email));
  }

  private Long crearSobre(UsuarioPrueba usuario, String asignacion, String mensual) {
    return sobres.crearSobre(usuario.id(), new CrearSobreRequest("Sobre", null, null, null,
        new BigDecimal(asignacion), new BigDecimal(mensual), 2)).id();
  }

  private void ingresarEnSobre(Long sobreId, String importe) {
    movimientos.crearMovimiento(titular.id(), new MovimientoRequest(
        "Ingreso manual", new BigDecimal(importe), TipoMovimiento.INGRESO, FECHA, sobreId, List.of()));
  }

  private Long crearGastoRecurrente(Long sobreId, String nombre) {
    return gastos.crearGasto(titular.id(),
        new GastoRequest(nombre, new BigDecimal("30"), (short) 1, sobreId)).id();
  }

  private Long idObligacion(Long gastoId, LocalDate periodo) {
    return jdbc.sql("""
        SELECT id FROM gastos_recurrentes_ejecuciones
        WHERE gasto_recurrente_id = :gasto AND periodo = :periodo
        """).param("gasto", gastoId).param("periodo", periodo).query(Long.class).single();
  }

  private boolean gastoActivo(Long gastoId) {
    return jdbc.sql("SELECT activo FROM gastos_recurrentes WHERE id = :id")
        .param("id", gastoId).query(Boolean.class).single();
  }

  private Map<String, Object> leerObligacion(Long id) {
    return jdbc.sql("SELECT * FROM gastos_recurrentes_ejecuciones WHERE id = :id")
        .param("id", id).query().singleRow();
  }

  private List<Map<String, Object>> leerObligacionesDelGasto(Long gastoId) {
    return jdbc.sql("SELECT * FROM gastos_recurrentes_ejecuciones WHERE gasto_recurrente_id = :id ORDER BY id")
        .param("id", gastoId).query().listOfRows();
  }

  private List<Map<String, Object>> leerIntentos(Long ejecucionId) {
    return jdbc.sql("SELECT * FROM gastos_recurrentes_ejecuciones_intentos WHERE ejecucion_id = :id ORDER BY id")
        .param("id", ejecucionId).query().listOfRows();
  }

  private Historial leerHistorial(UsuarioPrueba usuario) {
    return new Historial(
        jdbc.sql("SELECT * FROM movimientos WHERE usuario_id = :usuario ORDER BY id")
            .param("usuario", usuario.id()).query().listOfRows(),
        jdbc.sql("SELECT * FROM movimientos_presupuesto WHERE usuario_id = :usuario ORDER BY id")
            .param("usuario", usuario.id()).query().listOfRows());
  }

  private void comprobarSaldos(Long sobreId, String saldoSobre, String sinAsignar, String total) {
    var saldos = presupuesto.consultarSaldos(titular.id());
    assertThat(saldos.saldosSobres().get(sobreId)).as("saldo real del sobre").isEqualByComparingTo(saldoSobre);
    assertThat(saldos.sinAsignar()).as("dinero sin asignar").isEqualByComparingTo(sinAsignar);
    assertThat(jdbc.sql("""
        SELECT COALESCE(SUM(CASE WHEN tipo = 'INGRESO' THEN importe ELSE -importe END), 0)
        FROM movimientos WHERE usuario_id = :usuario
        """).param("usuario", titular.id()).query(BigDecimal.class).single())
        .as("saldo total del usuario").isEqualByComparingTo(total);
  }

  private record UsuarioPrueba(Long id, String autorizacion) {}
  private record Historial(List<Map<String, Object>> financiero, List<Map<String, Object>> presupuestario) {}
}
