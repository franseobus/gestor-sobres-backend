package com.example.demo.movimiento;

import static com.example.demo.movimiento.TipoMovimiento.GASTO;
import static com.example.demo.movimiento.TipoMovimiento.INGRESO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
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
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import com.example.demo.movimiento.dto.CoberturaMovimientoRequest;
import com.example.demo.movimiento.dto.MovimientoRequest;
import com.example.demo.movimiento.dto.MovimientoResponse;
import com.example.demo.presupuesto.MovimientoPresupuestoService;
import com.example.demo.presupuesto.dto.AsignarPresupuestoRequest;
import com.example.demo.seguridad.JwtService;
import com.example.demo.sobre.SobreService;
import com.example.demo.sobre.dto.CrearSobreRequest;
import com.example.demo.support.IsolatedPostgres;
import com.example.demo.usuario.UsuarioService;
import com.example.demo.usuario.dto.RegistroUsuarioRequest;

import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@IsolatedPostgres
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class EdicionIngresoTests {

  private static final LocalDate FECHA = LocalDate.of(2026, 1, 15);

  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private JdbcClient jdbc;
  @Autowired private UsuarioService usuarioService;
  @Autowired private SobreService sobreService;
  @Autowired private MovimientoService movimientoService;
  @Autowired private MovimientoPresupuestoService presupuestoService;
  @Autowired private JwtService jwtService;

  private Long usuarioId;
  private String token;

  @BeforeEach
  void registrarUsuarioSintetico() {
    String email = "edicion-ingreso-" + UUID.randomUUID() + "@example.test";
    usuarioId = usuarioService.registrarUsuario(
        new RegistroUsuarioRequest("Usuario de prueba", email, "contrasena-sintetica")).id();
    token = jwtService.generarToken(usuarioId, email);
  }

  @Test
  void rechazaReducirUnIngresoPorDebajoDeLoYaAsignado() throws Exception {
    Long sobre = crearSobre("Asignado");
    Long ingreso = crearMovimiento(INGRESO, "100", null);
    asignar(sobre, "80");
    comprobarSaldos("100", "20", Map.of("Asignado", euros("80")));

    comprobarRechazoSinCambios(ingreso, edicion(INGRESO, "60", null));
  }

  @Test
  void rechazaReducirUnIngresoPorDebajoDeLoYaGastadoSinSobre() throws Exception {
    Long ingreso = crearMovimiento(INGRESO, "100", null);
    crearMovimiento(GASTO, "70", null);
    comprobarSaldos("30", "30", Map.of());

    comprobarRechazoSinCambios(ingreso, edicion(INGRESO, "50", null));
  }

  @Test
  void rechazaReducirUnIngresoDirectoCuandoElSobreNoCubreLaReduccion() throws Exception {
    Long sobre = crearSobre("Origen");
    Long ingreso = crearMovimiento(INGRESO, "100", sobre);
    crearMovimiento(GASTO, "70", sobre);
    crearMovimiento(INGRESO, "50", null);
    comprobarSaldos("80", "50", Map.of("Origen", euros("30")));

    comprobarRechazoSinCambios(ingreso, edicion(INGRESO, "50", sobre));
  }

  @Test
  void rechazaCambiarElSobreDeUnIngresoYaGastadoEnElOrigen() throws Exception {
    Long origen = crearSobre("Origen");
    Long destino = crearSobre("Destino");
    Long ingreso = crearMovimiento(INGRESO, "100", origen);
    crearMovimiento(GASTO, "70", origen);
    comprobarSaldos("30", "0", Map.of("Origen", euros("30"), "Destino", euros("0")));

    comprobarRechazoSinCambios(ingreso, edicion(INGRESO, "100", destino));
  }

  @Test
  void rechazaConvertirUnIngresoEnGastoSiElSobreOriginalQuedaEnNegativo() throws Exception {
    Long origen = crearSobre("Origen");
    Long destino = crearSobre("Destino");
    Long ingreso = crearMovimiento(INGRESO, "100", origen);
    crearMovimiento(GASTO, "70", origen);
    crearMovimiento(INGRESO, "150", null);
    comprobarSaldos("180", "150", Map.of("Origen", euros("30"), "Destino", euros("0")));

    comprobarRechazoSinCambios(ingreso, edicion(GASTO, "20", destino));
  }

  @Test
  void revierteAsignacionYTransferenciaDeCoberturaSiElSobreOriginalQuedaEnNegativo()
      throws Exception {
    Long origen = crearSobre("Origen");
    Long destino = crearSobre("Destino");
    Long donante = crearSobre("Donante");
    Long ingreso = crearMovimiento(INGRESO, "100", origen);
    crearMovimiento(GASTO, "70", origen);
    crearMovimiento(INGRESO, "100", donante);
    crearMovimiento(INGRESO, "10", null);
    comprobarSaldos("140", "10",
        Map.of("Origen", euros("30"), "Destino", euros("0"), "Donante", euros("100")));

    var solicitud = new MovimientoRequest("Gasto con cobertura mixta", euros("20"), GASTO,
        FECHA.plusDays(1), destino, List.of(new CoberturaMovimientoRequest(donante, euros("10"))));

    MockHttpServletResponse respuesta = comprobarRechazoSinCambios(ingreso, solicitud);

    var error = objectMapper.readTree(respuesta.getContentAsByteArray());
    assertThat(error.path("status").asInt()).isEqualTo(HttpStatus.CONFLICT.value());
    assertThat(error.path("message").asString())
        .isEqualTo("No se puede editar el movimiento porque el saldo del sobre "
            + origen + " quedaría en negativo.");
  }

  @Test
  void permiteReducirUnIngresoHastaDejarElDineroSinAsignarEnCero() throws Exception {
    Long sobre = crearSobre("Asignado");
    Long ingreso = crearMovimiento(INGRESO, "100", null);
    asignar(sobre, "80");
    comprobarSaldos("100", "20", Map.of("Asignado", euros("80")));

    comprobarEdicionValida(ingreso, edicion(INGRESO, "80", null));

    comprobarSaldos("80", "0", Map.of("Asignado", euros("80")));
  }

  @Test
  void permiteReducirUnIngresoDirectoHastaDejarElSobreEnCero() throws Exception {
    Long sobre = crearSobre("Origen");
    Long ingreso = crearMovimiento(INGRESO, "100", sobre);
    crearMovimiento(GASTO, "70", sobre);
    comprobarSaldos("30", "0", Map.of("Origen", euros("30")));

    comprobarEdicionValida(ingreso, edicion(INGRESO, "70", sobre));

    comprobarSaldos("0", "0", Map.of("Origen", euros("0")));
  }

  @Test
  void conservaMovimientosYCoberturasAlRechazarUnaConversionSinFondos() throws Exception {
    Long sobre = crearSobre("Cubierto");
    Long ingreso = crearMovimiento(INGRESO, "100", null);
    crearMovimiento(GASTO, "70", sobre);
    comprobarSaldos("30", "30", Map.of("Cubierto", euros("0")));
    assertThat(movimientosPresupuestarios()).hasSize(1);

    MockHttpServletResponse respuesta =
        comprobarRechazoSinCambios(ingreso, edicion(GASTO, "20", null));

    assertThat(objectMapper.readTree(respuesta.getContentAsByteArray()).path("tipo").asString())
        .isEqualTo("COBERTURA_INSUFICIENTE");
  }

  private Long crearSobre(String nombre) {
    return sobreService.crearSobre(usuarioId,
        new CrearSobreRequest(nombre, null, null, null, BigDecimal.ZERO, BigDecimal.ZERO, 2)).id();
  }

  private Long crearMovimiento(TipoMovimiento tipo, String importe, Long sobreId) {
    return movimientoService.crearMovimiento(usuarioId,
        new MovimientoRequest("Movimiento inicial", euros(importe), tipo, FECHA, sobreId, List.of()))
        .id();
  }

  private void asignar(Long sobreId, String importe) {
    presupuestoService.asignar(usuarioId,
        new AsignarPresupuestoRequest(sobreId, euros(importe), "Asignación inicial"));
  }

  private MovimientoRequest edicion(TipoMovimiento tipo, String importe, Long sobreId) {
    return new MovimientoRequest("Movimiento editado", euros(importe), tipo, FECHA.plusDays(1),
        sobreId, List.of());
  }

  private MockHttpServletResponse editar(Long movimientoId, MovimientoRequest request)
      throws Exception {
    return mvc.perform(put("/api/movimientos/{id}", movimientoId)
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
        .contentType(MediaType.APPLICATION_JSON)
        .content(objectMapper.writeValueAsBytes(request))).andReturn().getResponse();
  }

  private MockHttpServletResponse comprobarRechazoSinCambios(Long movimientoId,
      MovimientoRequest request) throws Exception {
    Saldos saldosAnteriores = consultarSaldos();
    var financierosAnteriores = movimientosFinancieros();
    var presupuestariosAnteriores = movimientosPresupuestarios();

    MockHttpServletResponse respuesta = editar(movimientoId, request);

    assertAll(
        () -> assertThat(respuesta.getStatus()).as("estado HTTP de la edición")
            .isEqualTo(HttpStatus.CONFLICT.value()),
        () -> assertThat(consultarSaldos()).as("saldos persistidos tras la edición")
            .isEqualTo(saldosAnteriores),
        () -> assertThat(movimientosFinancieros()).as("filas de movimientos financieros")
            .isEqualTo(financierosAnteriores),
        () -> assertThat(movimientosPresupuestarios()).as("filas de movimientos presupuestarios")
            .isEqualTo(presupuestariosAnteriores));
    return respuesta;
  }

  private void comprobarEdicionValida(Long movimientoId, MovimientoRequest request) throws Exception {
    int cantidadMovimientos = movimientosFinancieros().size();
    var presupuestariosAnteriores = movimientosPresupuestarios();

    assertThat(editar(movimientoId, request).getStatus()).isEqualTo(HttpStatus.OK.value());

    MovimientoResponse guardado = movimientoService.obtenerMovimiento(usuarioId, movimientoId);
    assertThat(guardado.tipo()).isEqualTo(request.tipo());
    assertThat(guardado.importe()).isEqualByComparingTo(request.importe());
    assertThat(guardado.sobreId()).isEqualTo(request.sobreId());
    assertThat(guardado.concepto()).isEqualTo(request.concepto());
    assertThat(guardado.fecha()).isEqualTo(request.fecha());
    assertThat(movimientosFinancieros()).hasSize(cantidadMovimientos);
    assertThat(movimientosPresupuestarios()).isEqualTo(presupuestariosAnteriores);
  }

  private void comprobarSaldos(String total, String sinAsignar, Map<String, BigDecimal> sobres) {
    assertThat(consultarSaldos()).as("saldos de la base de datos")
        .isEqualTo(new Saldos(euros(total), euros(sinAsignar), sobres));
  }

  private Saldos consultarSaldos() {
    Map<String, BigDecimal> sobres = new LinkedHashMap<>();
    for (var sobre : sobreService.listarSobres(usuarioId)) {
      sobres.put(sobre.nombre(), presupuestoService.consultarSaldoSobre(usuarioId, sobre.id())
          .setScale(2));
    }
    return new Saldos(movimientoService.consultarSaldoTotal(usuarioId).setScale(2),
        presupuestoService.consultarSaldoSinAsignar(usuarioId).setScale(2), sobres);
  }

  private List<Map<String, Object>> movimientosFinancieros() {
    return jdbc.sql("SELECT * FROM movimientos WHERE usuario_id = :usuario ORDER BY id")
        .param("usuario", usuarioId).query().listOfRows();
  }

  private List<Map<String, Object>> movimientosPresupuestarios() {
    return jdbc.sql("SELECT * FROM movimientos_presupuesto WHERE usuario_id = :usuario ORDER BY id")
        .param("usuario", usuarioId).query().listOfRows();
  }

  private static BigDecimal euros(String importe) {
    return new BigDecimal(importe).setScale(2);
  }

  private record Saldos(BigDecimal total, BigDecimal sinAsignar, Map<String, BigDecimal> sobres) {}
}
