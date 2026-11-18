package com.example.demo.ingreso;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.example.demo.gasto.GastoService;
import com.example.demo.gasto.dto.GastoRequest;
import com.example.demo.ingreso.dto.ActualizarIngresoRequest;
import com.example.demo.ingreso.dto.DesactivarIngresoRequest;
import com.example.demo.ingreso.dto.IngresoRequest;
import com.example.demo.ingreso.dto.ReduccionPresupuestoRequest;
import com.example.demo.movimiento.MovimientoService;
import com.example.demo.movimiento.TipoMovimiento;
import com.example.demo.movimiento.dto.MovimientoRequest;
import com.example.demo.presupuesto.AsignacionMensualService;
import com.example.demo.presupuesto.MovimientoPresupuestoService;
import com.example.demo.presupuesto.MovimientoPresupuestoService.SaldosPresupuesto;
import com.example.demo.seguridad.JwtService;
import com.example.demo.sobre.SobreService;
import com.example.demo.sobre.dto.ActualizarSobreRequest;
import com.example.demo.sobre.dto.CrearSobreRequest;
import com.example.demo.support.IsolatedPostgres;
import com.example.demo.usuario.UsuarioService;
import com.example.demo.usuario.dto.RegistroUsuarioRequest;

import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@IsolatedPostgres
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class ReduccionPresupuestoIngresoTests {

  private static final String RUTA_INGRESO = "/api/ingresos-recurrentes/{id}";

  @Autowired private UsuarioService usuarios;
  @Autowired private JwtService jwt;
  @Autowired private IngresoService ingresos;
  @Autowired private SobreService sobres;
  @Autowired private GastoService gastos;
  @Autowired private AsignacionMensualService asignaciones;
  @Autowired private MovimientoPresupuestoService presupuesto;
  @Autowired private MovimientoService movimientos;
  @Autowired private JdbcClient jdbc;
  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper json;

  private Long usuarioId;
  private String autorizacion;

  @BeforeEach
  void registrarUsuarioSintetico() {
    String email = "reduccion-presupuesto-" + UUID.randomUUID() + "@example.test";
    usuarioId = usuarios.registrarUsuario(new RegistroUsuarioRequest(
        "Prueba de reducción de presupuesto", email, "contrasena-sintetica")).id();
    autorizacion = "Bearer " + jwt.generarToken(usuarioId, email);
  }

  @Test
  void rechazaReducirUnIngresoSiElPresupuestoQuedaPorDebajoDeLaSumaDeGastosActivos() throws Exception {
    Long ingreso = crearIngreso("Ingreso mensual", "100");
    Long sobre = crearSobre("Hogar", "0", "80");
    prepararPresupuestoPendiente(sobre, "100");
    crearGasto(sobre, "Primer gasto", "40");
    crearGasto(sobre, "Segundo gasto", "30");
    comprobarPresupuesto(sobre, "100");
    comprobarSaldos("20", Map.of(sobre, euros("80")));
    var antes = leerEstado();

    var respuesta = actualizarIngreso(ingreso, "60", reduccion(sobre, "40"));

    comprobarRechazoPorGastos(respuesta, antes);
  }

  @Test
  void rechazaDesactivarUnIngresoSiElPresupuestoQuedaPorDebajoDeLosGastosActivos() throws Exception {
    crearIngreso("Ingreso que permanece", "50");
    Long ingreso = crearIngreso("Ingreso que se desactiva", "80");
    Long sobre = crearSobre("Hogar", "100", "85");
    crearGasto(sobre, "Gasto activo", "70");
    comprobarPresupuesto(sobre, "100");
    comprobarSaldos("30", Map.of(sobre, euros("100")));
    var antes = leerEstado();

    var respuesta = desactivarIngreso(ingreso, reduccion(sobre, "50"));

    comprobarRechazoPorGastos(respuesta, antes);
  }

  @Test
  void rechazaTodosLosAjustesDistribuidosAunqueSoloElUltimoSobreIncumplaElMinimo() throws Exception {
    Long ingreso = crearIngreso("Ingreso mensual", "150");
    Long primero = crearSobre("Primer sobre", "0", "45");
    Long segundo = crearSobre("Segundo sobre", "0", "10");
    prepararPresupuestoPendiente(primero, "80");
    prepararPresupuestoPendiente(segundo, "70");
    crearGasto(primero, "Gasto del primer sobre", "30");
    crearGasto(segundo, "Gasto del segundo sobre", "50");
    comprobarPresupuesto(primero, "80");
    comprobarPresupuesto(segundo, "70");
    comprobarSaldos("95", Map.of(primero, euros("45"), segundo, euros("10")));
    var antes = leerEstado();

    var respuesta = actualizarIngreso(ingreso, "100", reduccion(primero, "20"), reduccion(segundo, "30"));

    comprobarRechazoPorGastos(respuesta, antes);
  }

  @Test
  void admiteReducirElPresupuestoHastaLaSumaExactaDeLosGastosActivos() throws Exception {
    Long ingreso = crearIngreso("Ingreso mensual", "100");
    Long sobre = crearSobre("Hogar", "100", "0");
    crearGasto(sobre, "Primer gasto", "40");
    crearGasto(sobre, "Segundo gasto", "30");
    asignaciones.procesarAsignacionesMensuales(usuarioId);
    movimientos.crearMovimiento(usuarioId, new MovimientoRequest(
        "Gasto manual", euros("40"), TipoMovimiento.GASTO, LocalDate.of(2026, 1, 15), sobre, List.of()));
    comprobarSaldos("0", Map.of(sobre, euros("60")));
    var antes = leerEstado();

    actualizarIngreso(ingreso, "70", reduccion(sobre, "30")).andExpect(status().isOk());

    comprobarIngreso(ingreso, "Ingreso actualizado", "70", true);
    comprobarPresupuesto(sobre, "70");
    comprobarSaldos("0", Map.of(sobre, euros("60")));
    comprobarHistoriales(antes, leerEstado());
  }

  @Test
  void permiteDesactivarUnIngresoYConservarUnSaldoRealSuperiorAlNuevoPresupuesto() throws Exception {
    crearIngreso("Ingreso que permanece", "60");
    Long ingreso = crearIngreso("Ingreso que se desactiva", "40");
    Long sobre = crearSobre("Hogar", "100", "0");
    crearGasto(sobre, "Gasto activo", "40");
    asignaciones.procesarAsignacionesMensuales(usuarioId);
    comprobarSaldos("0", Map.of(sobre, euros("100")));
    var antes = leerEstado();

    desactivarIngreso(ingreso, reduccion(sobre, "40"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.activo").value(false));

    comprobarIngreso(ingreso, "Ingreso que se desactiva", "40", false);
    comprobarPresupuesto(sobre, "60");
    comprobarSaldos("0", Map.of(sobre, euros("100")));
    comprobarHistoriales(antes, leerEstado());
  }

  @Test
  void admiteReducirElPresupuestoSinContarLosGastosDesactivados() throws Exception {
    Long ingreso = crearIngreso("Ingreso mensual", "100");
    Long sobre = crearSobre("Hogar", "100", "0");
    crearGasto(sobre, "Gasto activo", "30");
    Long inactivo = crearGasto(sobre, "Gasto que se desactiva", "50");
    gastos.desactivarGasto(usuarioId, inactivo);
    asignaciones.procesarAsignacionesMensuales(usuarioId);
    var antes = leerEstado();

    actualizarIngreso(ingreso, "50", reduccion(sobre, "50")).andExpect(status().isOk());

    comprobarIngreso(ingreso, "Ingreso actualizado", "50", true);
    comprobarPresupuesto(sobre, "50");
    comprobarSaldos("0", Map.of(sobre, euros("100")));
    var despues = leerEstado();
    assertThat(despues.gastos()).isEqualTo(antes.gastos());
    comprobarHistoriales(antes, despues);
  }

  @ParameterizedTest
  @ValueSource(strings = {"0", "30", "50"})
  void mantieneElRechazoSiLasReduccionesNoSumanExactamenteElAjusteNecesario(String total)
      throws Exception {
    Long ingreso = crearIngreso("Ingreso mensual", "100");
    Long sobre = crearSobre("Hogar", "100", "80");
    crearGasto(sobre, "Gasto activo", "40");
    var antes = leerEstado();

    var respuesta = total.equals("0")
        ? actualizarIngreso(ingreso, "60")
        : actualizarIngreso(ingreso, "60", reduccion(sobre, total));

    respuesta.andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message", containsString("Las reducciones presupuestarias deben sumar exactamente 40")));
    comprobarEstadoSinCambios(antes, leerEstado());
  }

  @Test
  void rechazaActualizarUnIngresoConElMismoSobreEnDosReduccionesAunqueElTotalCuadre() throws Exception {
    Long ingreso = crearIngreso("Ingreso mensual", "100");
    Long sobre = crearSobre("Hogar", "100", "80");
    crearGasto(sobre, "Gasto activo", "50");
    var antes = leerEstado();

    actualizarIngreso(ingreso, "60", reduccion(sobre, "15"), reduccion(sobre, "25"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.message").value("No puedes indicar el mismo sobre más de una vez"));

    comprobarEstadoSinCambios(antes, leerEstado());
  }

  @Test
  void rechazaDesactivarUnIngresoConElMismoSobreEnDosReduccionesAunqueElTotalCuadre() throws Exception {
    crearIngreso("Ingreso que permanece", "60");
    Long ingreso = crearIngreso("Ingreso que se desactiva", "40");
    Long sobre = crearSobre("Hogar", "100", "80");
    crearGasto(sobre, "Gasto activo", "50");
    var antes = leerEstado();

    desactivarIngreso(ingreso, reduccion(sobre, "15"), reduccion(sobre, "25"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.message").value("No puedes indicar el mismo sobre más de una vez"));

    comprobarEstadoSinCambios(antes, leerEstado());
  }

  @Test
  void laEdicionDirectaDelSobreYaRechazaUnPresupuestoInferiorALosGastosActivos() throws Exception {
    crearIngreso("Ingreso mensual", "100");
    Long sobre = crearSobre("Hogar", "100", "80");
    crearGasto(sobre, "Primer gasto", "40");
    crearGasto(sobre, "Segundo gasto", "30");
    var antes = leerEstado();

    var respuesta = enviar(put("/api/sobres/{id}", sobre),
        new ActualizarSobreRequest("Nombre modificado", null, null, null, euros("60"), 2));

    comprobarRechazoPorGastos(respuesta, antes);
  }

  @Test
  void elAltaDeGastosAdmiteElLimiteExactoSinContarLosDesactivados() throws Exception {
    crearIngreso("Ingreso mensual", "100");
    Long sobre = crearSobre("Hogar", "100", "0");
    crearGasto(sobre, "Gasto activo", "70");
    Long inactivo = crearGasto(sobre, "Gasto desactivado", "30");
    gastos.desactivarGasto(usuarioId, inactivo);
    var antes = leerEstado();

    enviar(post("/api/gastos-recurrentes"),
        new GastoRequest("Nuevo gasto", euros("30.00"), (short) 1, sobre))
        .andExpect(status().isCreated());

    var confirmado = leerEstado();
    assertThat(confirmado.gastos()).hasSize(3).anySatisfy(fila -> assertThat(fila)
        .containsEntry("nombre", "Nuevo gasto")
        .containsEntry("sobre_id", sobre)
        .containsEntry("importe", euros("30.00"))
        .containsEntry("activo", true));
    comprobarHistoriales(antes, confirmado);

    enviar(post("/api/gastos-recurrentes"),
        new GastoRequest("Fuera de presupuesto", euros("1.00"), (short) 1, sobre))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error").value(
            "Los gastos periódicos activos del sobre sumarían 101.00 €, superando su presupuesto mensual de 100.00 €"));
    comprobarEstadoSinCambios(confirmado, leerEstado());
  }

  @Test
  void alEditarUnGastoElImporteNuevoSustituyeAlAnteriorEnElCalculoDelMinimo() throws Exception {
    crearIngreso("Ingreso mensual", "100");
    Long sobre = crearSobre("Hogar", "100", "0");
    crearGasto(sobre, "Otro gasto activo", "70");
    Long gasto = crearGasto(sobre, "Gasto que se edita", "10");
    var antes = leerEstado();

    enviar(put("/api/gastos-recurrentes/{id}", gasto),
        new GastoRequest("Gasto editado", euros("30.00"), (short) 1, sobre))
        .andExpect(status().isOk());

    var confirmado = leerEstado();
    assertThat(confirmado.gastos()).hasSize(2).anySatisfy(fila -> assertThat(fila)
        .containsEntry("id", gasto)
        .containsEntry("nombre", "Gasto editado")
        .containsEntry("importe", euros("30.00")));
    comprobarHistoriales(antes, confirmado);

    enviar(put("/api/gastos-recurrentes/{id}", gasto),
        new GastoRequest("Fuera de presupuesto", euros("31.00"), (short) 1, sobre))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error").value(
            "Los gastos periódicos activos del sobre sumarían 101.00 €, superando su presupuesto mensual de 100.00 €"));
    comprobarEstadoSinCambios(confirmado, leerEstado());
  }

  private void comprobarRechazoPorGastos(ResultActions respuesta, Estado antes) {
    var despues = leerEstado();
    assertAll(
        () -> respuesta.andExpect(status().isConflict())
            .andExpect(jsonPath("$.error", containsString("gastos periódicos activos"))),
        () -> comprobarEstadoSinCambios(antes, despues));
  }

  private void comprobarEstadoSinCambios(Estado antes, Estado despues) {
    assertAll(
        () -> assertThat(despues.ingresos()).as("configuraciones de ingresos persistidas")
            .isEqualTo(antes.ingresos()),
        () -> assertThat(despues.sobres()).as("presupuestos y seguimiento mensual persistidos")
            .isEqualTo(antes.sobres()),
        () -> assertThat(despues.gastos()).as("configuraciones de gastos persistidas")
            .isEqualTo(antes.gastos()),
        () -> assertThat(despues.saldos()).as("saldos definitivos").isEqualTo(antes.saldos()),
        () -> comprobarHistoriales(antes, despues));
  }

  private void comprobarHistoriales(Estado antes, Estado despues) {
    assertAll(
        () -> assertThat(despues.financieros()).as("movimientos financieros").isEqualTo(antes.financieros()),
        () -> assertThat(despues.presupuestarios()).as("movimientos presupuestarios")
            .isEqualTo(antes.presupuestarios()));
  }

  private Estado leerEstado() {
    return new Estado(
        leerFilas("SELECT * FROM ingresos_recurrentes WHERE usuario_id = :usuario ORDER BY id"),
        leerFilas("SELECT * FROM sobres WHERE usuario_id = :usuario ORDER BY id"),
        leerFilas("SELECT * FROM gastos_recurrentes WHERE usuario_id = :usuario ORDER BY id"),
        leerFilas("SELECT * FROM movimientos WHERE usuario_id = :usuario ORDER BY id"),
        leerFilas("SELECT * FROM movimientos_presupuesto WHERE usuario_id = :usuario ORDER BY id"),
        presupuesto.consultarSaldos(usuarioId));
  }

  private List<Map<String, Object>> leerFilas(String consulta) {
    return jdbc.sql(consulta).param("usuario", usuarioId).query().listOfRows();
  }

  private void comprobarIngreso(Long id, String nombre, String importe, boolean activo) {
    var fila = jdbc.sql("""
        SELECT nombre, importe, activo FROM ingresos_recurrentes WHERE id = :id AND usuario_id = :usuario
        """).param("id", id).param("usuario", usuarioId).query().singleRow();
    assertThat(fila).containsEntry("nombre", nombre).containsEntry("activo", activo);
    assertThat((BigDecimal) fila.get("importe")).isEqualByComparingTo(importe);
  }

  private void comprobarPresupuesto(Long id, String esperado) {
    assertThat(jdbc.sql("SELECT presupuesto_mensual FROM sobres WHERE id = :id AND usuario_id = :usuario")
        .param("id", id).param("usuario", usuarioId).query(BigDecimal.class).single())
        .isEqualByComparingTo(esperado);
  }

  private void comprobarSaldos(String sinAsignar, Map<Long, BigDecimal> saldosSobres) {
    var saldos = presupuesto.consultarSaldos(usuarioId);
    assertThat(saldos.sinAsignar()).as("dinero sin asignar").isEqualByComparingTo(sinAsignar);
    assertThat(saldos.saldosSobres()).as("saldos de sobres").containsOnlyKeys(saldosSobres.keySet());
    saldosSobres.forEach((id, saldo) -> assertThat(saldos.saldosSobres().get(id)).isEqualByComparingTo(saldo));
  }

  private ResultActions actualizarIngreso(Long id, String importe, ReduccionPresupuestoRequest... reducciones)
      throws Exception {
    return enviar(put(RUTA_INGRESO, id),
        new ActualizarIngresoRequest("Ingreso actualizado", euros(importe), List.of(reducciones)));
  }

  private ResultActions desactivarIngreso(Long id, ReduccionPresupuestoRequest... reducciones) throws Exception {
    return enviar(patch(RUTA_INGRESO + "/desactivar", id), new DesactivarIngresoRequest(List.of(reducciones)));
  }

  private ResultActions enviar(MockHttpServletRequestBuilder peticion, Object cuerpo) throws Exception {
    return mvc.perform(peticion.header(HttpHeaders.AUTHORIZATION, autorizacion)
        .contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsBytes(cuerpo)));
  }

  private Long crearIngreso(String nombre, String importe) {
    return ingresos.crearIngreso(usuarioId, new IngresoRequest(nombre, euros(importe))).id();
  }

  private Long crearSobre(String nombre, String mensual, String inicial) {
    return sobres.crearSobre(usuarioId, new CrearSobreRequest(
        nombre, null, null, null, euros(inicial), euros(mensual), 2)).id();
  }

  private void prepararPresupuestoPendiente(Long sobre, String importe) {
    // Representa un presupuesto vigente pendiente de asignación después del alta.
    assertThat(jdbc.sql("""
        UPDATE sobres SET presupuesto_mensual = :importe WHERE id = :sobre AND usuario_id = :usuario
        """).param("importe", euros(importe)).param("sobre", sobre).param("usuario", usuarioId).update()).isOne();
  }

  private Long crearGasto(Long sobre, String nombre, String importe) {
    return gastos.crearGasto(usuarioId, new GastoRequest(nombre, euros(importe), (short) 1, sobre)).id();
  }

  private static ReduccionPresupuestoRequest reduccion(Long sobre, String importe) {
    return new ReduccionPresupuestoRequest(sobre, euros(importe));
  }

  private static BigDecimal euros(String importe) {
    return new BigDecimal(importe);
  }

  private record Estado(
      List<Map<String, Object>> ingresos,
      List<Map<String, Object>> sobres,
      List<Map<String, Object>> gastos,
      List<Map<String, Object>> financieros,
      List<Map<String, Object>> presupuestarios,
      SaldosPresupuesto saldos) {}
}
