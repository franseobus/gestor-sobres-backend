package com.example.demo.sobre;

import static com.example.demo.movimiento.TipoMovimiento.GASTO;
import static com.example.demo.movimiento.TipoMovimiento.INGRESO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import com.example.demo.ingreso.IngresoService;
import com.example.demo.ingreso.dto.IngresoRequest;
import com.example.demo.movimiento.MovimientoService;
import com.example.demo.movimiento.TipoMovimiento;
import com.example.demo.movimiento.dto.CoberturaMovimientoRequest;
import com.example.demo.movimiento.dto.MovimientoRequest;
import com.example.demo.presupuesto.AsignacionMensualService;
import com.example.demo.presupuesto.MovimientoPresupuestoService;
import com.example.demo.presupuesto.MovimientoPresupuestoService.SaldosPresupuesto;
import com.example.demo.presupuesto.dto.AsignarPresupuestoRequest;
import com.example.demo.presupuesto.dto.RetirarPresupuestoRequest;
import com.example.demo.presupuesto.dto.TransferirPresupuestoRequest;
import com.example.demo.seguridad.JwtService;
import com.example.demo.sobre.dto.CrearSobreRequest;
import com.example.demo.support.IsolatedPostgres;
import com.example.demo.usuario.UsuarioService;
import com.example.demo.usuario.dto.RegistroUsuarioRequest;

import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@IsolatedPostgres
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class OperacionesSobreDesactivadoTests {

  private static final String MOVIMIENTOS = "/api/movimientos";
  private static final String GASTOS_RECURRENTES = "/api/gastos-recurrentes";
  private static final String MENSAJE_SOBRE_DESACTIVADO =
      "No se pueden realizar operaciones financieras en un sobre desactivado.";
  private static final String MENSAJE_SOBRE_ORIGINAL_DESACTIVADO =
      "No se puede editar un movimiento asociado a un sobre desactivado.";
  private static final LocalDate FECHA = LocalDate.of(2026, 1, 15);

  @Autowired private UsuarioService usuarios;
  @Autowired private JwtService jwt;
  @Autowired private SobreService sobres;
  @Autowired private IngresoService ingresos;
  @Autowired private MovimientoService movimientos;
  @Autowired private MovimientoPresupuestoService presupuesto;
  @Autowired private AsignacionMensualService asignaciones;
  @Autowired private GastoService gastos;
  @Autowired private JdbcClient jdbc;
  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper json;

  private Long usuarioId;
  private String autorizacion;

  @BeforeEach
  void registrarUsuarioSintetico() {
    String email = "sobre-desactivado-" + UUID.randomUUID() + "@example.test";
    usuarioId = usuarios.registrarUsuario(new RegistroUsuarioRequest(
        "Prueba de sobre desactivado", email, "contrasena-sintetica")).id();
    autorizacion = "Bearer " + jwt.generarToken(usuarioId, email);
  }

  @Test
  void rechazaRegistrarUnIngresoManualEnUnSobreDesactivado() throws Exception {
    var archivado = archivarSobreConHistorial();
    var antes = leerEstado();

    var respuesta = enviar(post(MOVIMIENTOS), solicitud(INGRESO, "Ingreso nuevo", "10", archivado.sobre()));

    comprobarRechazo(respuesta, antes, MENSAJE_SOBRE_DESACTIVADO);
  }

  @Test
  void rechazaRegistrarUnGastoManualEnUnSobreDesactivadoAunqueHayaDineroSinAsignar() throws Exception {
    var archivado = archivarSobreConHistorial();
    var antes = leerEstado();

    var respuesta = enviar(post(MOVIMIENTOS), solicitud(GASTO, "Gasto nuevo", "10", archivado.sobre()));

    comprobarRechazo(respuesta, antes, MENSAJE_SOBRE_DESACTIVADO);
  }

  @Test
  void rechazaAsignarDineroDirectamenteAUnSobreDesactivado() throws Exception {
    var archivado = archivarSobreConHistorial();
    var antes = leerEstado();

    var respuesta = enviar(post("/api/presupuestos/asignaciones"),
        new AsignarPresupuestoRequest(archivado.sobre(), euros("10"), "Asignación directa"));

    comprobarRechazo(respuesta, antes, MENSAJE_SOBRE_DESACTIVADO);
  }

  @Test
  void rechazaRetirarDineroDeUnSobreDesactivadoAunqueTengaSaldoResidual() throws Exception {
    var archivado = archivarSobreConHistorial();
    // Reproduce un saldo residual de datos anteriores sin usar una escritura que A3 debe rechazar.
    jdbc.sql("""
        INSERT INTO movimientos (usuario_id, sobre_id, tipo, concepto, importe, fecha)
        VALUES (:usuario, :sobre, 'INGRESO', 'Ingreso residual histórico', 20, :fecha)
        """).param("usuario", usuarioId).param("sobre", archivado.sobre()).param("fecha", FECHA).update();
    comprobarSaldo(archivado.sobre(), "20");
    var antes = leerEstado();

    var respuesta = enviar(post("/api/presupuestos/retiradas"),
        new RetirarPresupuestoRequest(archivado.sobre(), euros("10"), "Retirada directa"));

    comprobarRechazo(respuesta, antes, MENSAJE_SOBRE_DESACTIVADO);
  }

  @Test
  void rechazaTransferirDineroHaciaUnSobreDesactivado() throws Exception {
    var archivado = archivarSobreConHistorial();
    Long origen = crearSobre("Origen activo", "0");
    crearMovimiento(INGRESO, "Fondos del origen", "30", origen);
    var antes = leerEstado();

    var respuesta = enviar(post("/api/presupuestos/transferencias"),
        new TransferirPresupuestoRequest(origen, archivado.sobre(), euros("10"), "Transferencia"));

    comprobarRechazo(respuesta.andExpect(jsonPath("$.message")
        .value("Solo se pueden realizar transferencias entre sobres activos")), antes);
  }

  @Test
  void rechazaUtilizarUnSobreDesactivadoComoOrigenDeCobertura() throws Exception {
    var archivado = archivarSobreConHistorial();
    var antes = leerEstado();
    assertThat(antes.saldos().sinAsignar()).isEqualByComparingTo("60");

    var respuesta = enviar(post(MOVIMIENTOS),
        solicitud(GASTO, "Gasto con cobertura", "70", null, cobertura(archivado.sobre(), "10")));

    comprobarRechazo(respuesta.andExpect(jsonPath("$.error")
        .value("No se puede utilizar un sobre desactivado como cobertura.")), antes);
  }

  @Test
  void rechazaTrasladarUnMovimientoDeUnSobreActivoAUnoDesactivado() throws Exception {
    var archivado = archivarSobreConHistorial();
    Long origen = crearSobre("Origen activo", "0");
    Long ingreso = crearMovimiento(INGRESO, "Ingreso de origen", "30", origen);
    var antes = leerEstado();

    var respuesta = editar(ingreso, solicitud(INGRESO, "Ingreso trasladado", "30", archivado.sobre()));

    comprobarRechazo(respuesta, antes, MENSAJE_SOBRE_DESACTIVADO);
  }

  @Test
  void rechazaEditarUnIngresoHistoricoDeUnSobreDesactivado() throws Exception {
    var archivado = archivarSobreConHistorial();
    var antes = leerEstado();

    var respuesta = editar(archivado.ingreso(), solicitud(INGRESO, "Ingreso editado", "110", archivado.sobre()));

    comprobarRechazo(respuesta, antes, MENSAJE_SOBRE_ORIGINAL_DESACTIVADO);
  }

  @Test
  void rechazaEditarUnGastoHistoricoDeUnSobreDesactivado() throws Exception {
    var archivado = archivarSobreConHistorial();
    var antes = leerEstado();

    var respuesta = editar(archivado.gasto(), solicitud(GASTO, "Gasto editado", "30", archivado.sobre()));

    comprobarRechazo(respuesta, antes, MENSAJE_SOBRE_ORIGINAL_DESACTIVADO);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void rechazaTrasladarUnMovimientoHistoricoDeUnSobreDesactivado(boolean destinoActivo) throws Exception {
    var archivado = archivarSobreConHistorial();
    Long destino = destinoActivo ? crearSobre("Destino activo", "0") : null;
    var antes = leerEstado();

    var respuesta = editar(archivado.gasto(), solicitud(GASTO, "Gasto trasladado", "40", destino));

    comprobarRechazo(respuesta, antes, MENSAJE_SOBRE_ORIGINAL_DESACTIVADO);
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void rechazaCrearOModificarUnGastoRecurrenteConDestinoDesactivado(boolean editarGasto) throws Exception {
    ingresos.crearIngreso(usuarioId, new IngresoRequest("Ingreso mensual", euros("100")));
    Long inactivo = crearSobre("Archivado", "60");
    sobres.desactivarSobre(usuarioId, inactivo);
    var peticion = post(GASTOS_RECURRENTES);
    if (editarGasto) {
      Long activo = crearSobre("Activo", "40");
      Long gasto = gastos.crearGasto(usuarioId, new GastoRequest("Gasto activo", euros("10"), (short) 1, activo)).id();
      peticion = put(GASTOS_RECURRENTES + "/{id}", gasto);
    }
    var antes = leerEstado();

    var respuesta = enviar(peticion, new GastoRequest("Gasto en archivado", euros("10"), (short) 1, inactivo));

    comprobarRechazo(respuesta.andExpect(jsonPath("$.error")
        .value("No se pueden asociar gastos periódicos a un sobre desactivado")), antes);
  }

  @Test
  void excluyeDeLaAsignacionMensualUnSobreDesactivadoConPresupuestoPositivo() {
    ingresos.crearIngreso(usuarioId, new IngresoRequest("Ingreso mensual", euros("100")));
    Long inactivo = crearSobre("Archivado", "0");
    Long activo = crearSobre("Activo", "0");
    // Ambos presupuestos deben seguir pendientes para comprobar que solo se procesa el sobre activo.
    assertThat(jdbc.sql("""
        UPDATE sobres SET presupuesto_mensual = CASE WHEN id = :inactivo THEN 60 ELSE 40 END
        WHERE usuario_id = :usuario AND id IN (:inactivo, :activo)
        """).param("inactivo", inactivo).param("activo", activo)
        .param("usuario", usuarioId).update()).isEqualTo(2);
    sobres.desactivarSobre(usuarioId, inactivo);
    var antes = leerEstado();
    assertThat(antes.saldos().sinAsignar()).isEqualByComparingTo("100");

    asignaciones.procesarAsignacionesMensuales(usuarioId);

    var despues = leerEstado();
    comprobarSaldo(inactivo, "0");
    comprobarSaldo(activo, "40");
    assertThat(despues.saldos().sinAsignar()).isEqualByComparingTo("60");
    assertThat(despues.financieros()).isEqualTo(antes.financieros());
    assertThat(despues.presupuestarios()).singleElement().satisfies(fila -> assertThat(fila)
        .containsEntry("sobre_id", activo)
        .containsEntry("tipo", "ASIGNACION")
        .containsEntry("importe", euros("40.00")));
    assertThat(filaSobre(despues, inactivo)).isEqualTo(filaSobre(antes, inactivo));
  }

  @Test
  void permiteConsultarElHistorialFinancieroYPresupuestarioDelSobreDesactivado() throws Exception {
    var archivado = archivarSobreConHistorial();
    var antes = leerEstado();

    mvc.perform(get("/api/movimientos/sobre/{id}", archivado.sobre()).header(HttpHeaders.AUTHORIZATION, autorizacion))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[*].tipo", containsInAnyOrder("INGRESO", "GASTO")));
    mvc.perform(get("/api/presupuesto/sobres/{id}/movimientos", archivado.sobre())
            .header(HttpHeaders.AUTHORIZATION, autorizacion))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.content[*].tipo", containsInAnyOrder("INGRESO", "GASTO", "RETIRADA")))
        .andExpect(jsonPath("$.content[*].origen", containsInAnyOrder("MOVIMIENTO", "MOVIMIENTO", "PRESUPUESTO")));

    comprobarEstadoSinCambios(antes, leerEstado());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void unaCompensacionHistoricaNoDebeDevolverDineroAUnSobreDesactivado(boolean gastoYaAsociadoAlActivo)
      throws Exception {
    Long origenCobertura = crearSobre("Origen de cobertura", "0");
    Long activo = crearSobre("Sobre activo", "0");
    crearMovimiento(INGRESO, "Fondos para la cobertura", "100", origenCobertura);
    crearMovimiento(INGRESO, "Fondos del sobre activo", "40", activo);
    Long gasto = movimientos.crearMovimiento(usuarioId,
        solicitud(GASTO, "Gasto con retirada", "40", null, cobertura(origenCobertura, "40"))).id();

    if (gastoYaAsociadoAlActivo) {
      // Dato histórico sintético con una retirada enlazada que permanece al cambiar el sobre del gasto.
      asociarGastoHistoricoASobre(gasto, activo);
    }
    sobres.desactivarSobre(usuarioId, origenCobertura);
    comprobarSaldo(origenCobertura, "0");
    var antes = leerEstado();
    assertThat(antes.presupuestarios()).anySatisfy(fila -> assertThat(fila)
        .containsEntry("sobre_id", origenCobertura)
        .containsEntry("movimiento_id", gasto)
        .containsEntry("tipo", "RETIRADA")
        .containsEntry("importe", euros("-40.00")));

    var respuesta = editar(gasto, solicitud(GASTO, "Gasto editado", "30", activo));

    comprobarRechazoPorCompensacion(respuesta, antes);
    comprobarSaldo(origenCobertura, "0");
  }

  @Test
  void rechazaCompensarUnaAsignacionHistoricaEnUnSobreDesactivado() throws Exception {
    Long sobreAsignado = crearSobre("Sobre de la asignación original", "0");
    Long activo = crearSobre("Sobre activo", "0");
    crearMovimiento(INGRESO, "Fondos sin asignar", "100", null);
    crearMovimiento(INGRESO, "Fondos del sobre activo", "40", activo);
    Long gasto = crearMovimiento(GASTO, "Gasto con asignación automática", "40", sobreAsignado);
    asociarGastoHistoricoASobre(gasto, activo);
    sobres.desactivarSobre(usuarioId, sobreAsignado);
    comprobarSaldo(sobreAsignado, "0");
    var antes = leerEstado();
    assertThat(antes.presupuestarios()).anySatisfy(fila -> assertThat(fila)
        .containsEntry("sobre_id", sobreAsignado)
        .containsEntry("movimiento_id", gasto)
        .containsEntry("tipo", "ASIGNACION")
        .containsEntry("importe", euros("40.00")));

    var respuesta = editar(gasto, solicitud(GASTO, "Gasto editado", "30", activo));

    comprobarRechazoPorCompensacion(respuesta, antes);
  }

  @Test
  void rechazaTodasLasCompensacionesSiSoloUnaTransferenciaAfectaAUnSobreDesactivado() throws Exception {
    Long origenDesactivado = crearSobre("Primer origen", "0");
    Long origenActivo = crearSobre("Segundo origen", "0");
    Long destino = crearSobre("Destino", "0");
    crearMovimiento(INGRESO, "Fondos del primer origen", "100", origenDesactivado);
    crearMovimiento(INGRESO, "Fondos del segundo origen", "100", origenActivo);
    Long gasto = movimientos.crearMovimiento(usuarioId, solicitud(GASTO, "Gasto con dos transferencias", "40",
        destino, cobertura(origenDesactivado, "20"), cobertura(origenActivo, "20"))).id();
    sobres.desactivarSobre(usuarioId, origenDesactivado);
    comprobarSaldo(origenDesactivado, "0");
    var antes = leerEstado();
    assertThat(antes.presupuestarios().stream().filter(fila -> gasto.equals(fila.get("movimiento_id"))))
        .extracting(fila -> fila.get("sobre_id"))
        .containsExactly(origenDesactivado, destino, origenActivo, destino);

    var respuesta = editar(gasto, solicitud(GASTO, "Gasto editado", "30", destino));

    comprobarRechazoPorCompensacion(respuesta, antes);
  }

  @Test
  void editaYCompensaUnaRetiradaCuandoTodosLosSobresSiguenActivos() throws Exception {
    Long origen = crearSobre("Origen de cobertura", "0");
    Long destino = crearSobre("Destino", "0");
    crearMovimiento(INGRESO, "Fondos de cobertura", "100", origen);
    crearMovimiento(INGRESO, "Fondos del destino", "40", destino);
    Long gasto = movimientos.crearMovimiento(usuarioId,
        solicitud(GASTO, "Gasto con retirada", "40", null, cobertura(origen, "40"))).id();
    comprobarSaldo(origen, "60");
    var antes = leerEstado();

    editar(gasto, solicitud(GASTO, "Gasto editado", "30", destino)).andExpect(status().isOk());

    var despues = leerEstado();
    comprobarSaldo(origen, "100");
    comprobarSaldo(destino, "10");
    assertThat(despues.saldos().sinAsignar()).isZero();
    assertThat(despues.financieros()).hasSize(antes.financieros().size()).anySatisfy(fila -> assertThat(fila)
        .containsEntry("id", gasto).containsEntry("sobre_id", destino).containsEntry("importe", euros("30.00")));
    assertThat(despues.presupuestarios()).hasSize(2).satisfies(filas -> {
      assertThat(filas.getFirst()).isEqualTo(antes.presupuestarios().getFirst());
      assertThat(filas.getLast()).containsEntry("sobre_id", origen).containsEntry("movimiento_id", gasto)
          .containsEntry("tipo", "ASIGNACION").containsEntry("importe", euros("40.00"));
    });
  }

  @Test
  void permiteLaAsignacionYLaRetiradaDirectasEnUnSobreActivo() throws Exception {
    Long sobre = crearSobre("Sobre activo", "0");
    crearMovimiento(INGRESO, "Fondos sin asignar", "100", null);
    var antes = leerEstado();

    enviar(post("/api/presupuestos/asignaciones"),
        new AsignarPresupuestoRequest(sobre, euros("60"), "Asignación directa"))
        .andExpect(status().isCreated());
    enviar(post("/api/presupuestos/retiradas"),
        new RetirarPresupuestoRequest(sobre, euros("20"), "Retirada directa"))
        .andExpect(status().isCreated());

    var despues = leerEstado();
    comprobarSaldo(sobre, "40");
    assertThat(despues.saldos().sinAsignar()).isEqualByComparingTo("60");
    assertThat(despues.financieros()).isEqualTo(antes.financieros());
    assertThat(despues.presupuestarios()).extracting(fila -> fila.get("tipo"))
        .containsExactly("ASIGNACION", "RETIRADA");
  }

  @Test
  void distingueSobresAjenosOInexistentesDeLosPropiosDesactivados() throws Exception {
    Long otroUsuario = usuarios.registrarUsuario(new RegistroUsuarioRequest("Otro usuario",
        "otro-sobre-" + UUID.randomUUID() + "@example.test", "contrasena-sintetica")).id();
    Long sobreAjeno = sobres.crearSobre(otroUsuario, new CrearSobreRequest(
        "Sobre ajeno", null, null, null, BigDecimal.ZERO, BigDecimal.ZERO, 2)).id();
    sobres.desactivarSobre(otroUsuario, sobreAjeno);
    crearMovimiento(INGRESO, "Fondos sin asignar", "100", null);
    var antes = leerEstado();

    for (Long sobre : List.of(sobreAjeno, Long.MAX_VALUE)) {
      for (var respuesta : List.of(
          enviar(post(MOVIMIENTOS), solicitud(INGRESO, "Ingreso ajeno", "10", sobre)),
          enviar(post("/api/presupuestos/asignaciones"), new AsignarPresupuestoRequest(sobre, euros("10"), null)),
          enviar(post("/api/presupuestos/retiradas"), new RetirarPresupuestoRequest(sobre, euros("10"), null)))) {
        respuesta.andExpect(status().isNotFound())
            .andExpect(jsonPath("$.message").value("Sobre no encontrado"));
      }
    }

    comprobarEstadoSinCambios(antes, leerEstado());
    assertThat(sobres.obtenerSobre(otroUsuario, sobreAjeno).activo()).isFalse();
    assertThat(presupuesto.consultarSaldoSobre(otroUsuario, sobreAjeno)).isZero();
  }

  private void asociarGastoHistoricoASobre(Long gasto, Long sobre) {
    assertThat(jdbc.sql("UPDATE movimientos SET sobre_id = :sobre WHERE id = :id AND usuario_id = :usuario")
        .param("sobre", sobre).param("id", gasto).param("usuario", usuarioId).update()).isOne();
  }

  private void comprobarRechazoPorCompensacion(ResultActions respuesta, Estado antes) {
    var despues = leerEstado();
    assertAll(
        () -> respuesta.andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(
            "No se puede editar el movimiento porque una compensación presupuestaria afecta a un sobre desactivado.")),
        () -> comprobarEstadoSinCambios(antes, despues));
  }

  private SobreArchivado archivarSobreConHistorial() {
    Long sobre = crearSobre("Archivado", "0");
    Long ingreso = crearMovimiento(INGRESO, "Ingreso histórico", "100", sobre);
    Long gasto = crearMovimiento(GASTO, "Gasto histórico", "40", sobre);
    assertThat(sobres.desactivarSobre(usuarioId, sobre).activo()).isFalse();
    comprobarSaldo(sobre, "0");
    return new SobreArchivado(sobre, ingreso, gasto);
  }

  private void comprobarRechazo(ResultActions respuesta, Estado antes) {
    var despues = leerEstado();
    assertAll(
        () -> respuesta.andExpect(status().isConflict()),
        () -> comprobarEstadoSinCambios(antes, despues));
  }

  private void comprobarRechazo(ResultActions respuesta, Estado antes, String mensaje) {
    assertAll(
        () -> comprobarRechazo(respuesta, antes),
        () -> respuesta.andExpect(jsonPath("$.message").value(mensaje)));
  }

  private void comprobarEstadoSinCambios(Estado antes, Estado despues) {
    assertAll(
        () -> assertThat(despues.sobres()).as("sobres y seguimiento mensual").isEqualTo(antes.sobres()),
        () -> assertThat(despues.recurrentes()).as("gastos recurrentes").isEqualTo(antes.recurrentes()),
        () -> assertThat(despues.financieros()).as("movimientos financieros").isEqualTo(antes.financieros()),
        () -> assertThat(despues.presupuestarios()).as("movimientos presupuestarios")
            .isEqualTo(antes.presupuestarios()),
        () -> assertThat(despues.saldos()).as("saldos definitivos").isEqualTo(antes.saldos()));
  }

  private Estado leerEstado() {
    return new Estado(
        leerFilas("SELECT * FROM sobres WHERE usuario_id = :usuario ORDER BY id"),
        leerFilas("SELECT * FROM gastos_recurrentes WHERE usuario_id = :usuario ORDER BY id"),
        leerFilas("SELECT * FROM movimientos WHERE usuario_id = :usuario ORDER BY id"),
        leerFilas("SELECT * FROM movimientos_presupuesto WHERE usuario_id = :usuario ORDER BY id"),
        presupuesto.consultarSaldos(usuarioId));
  }

  private List<Map<String, Object>> leerFilas(String consulta) {
    return jdbc.sql(consulta).param("usuario", usuarioId).query().listOfRows();
  }

  private Map<String, Object> filaSobre(Estado estado, Long sobre) {
    return estado.sobres().stream().filter(fila -> sobre.equals(fila.get("id"))).findFirst().orElseThrow();
  }

  private void comprobarSaldo(Long sobre, String saldo) {
    assertThat(presupuesto.consultarSaldoSobre(usuarioId, sobre)).isEqualByComparingTo(saldo);
  }

  private Long crearSobre(String nombre, String mensual) {
    return sobres.crearSobre(usuarioId, new CrearSobreRequest(
        nombre, null, null, null, BigDecimal.ZERO, euros(mensual), 2)).id();
  }

  private Long crearMovimiento(TipoMovimiento tipo, String concepto, String importe, Long sobre) {
    return movimientos.crearMovimiento(usuarioId, solicitud(tipo, concepto, importe, sobre)).id();
  }

  private static MovimientoRequest solicitud(TipoMovimiento tipo, String concepto, String importe, Long sobre,
      CoberturaMovimientoRequest... coberturas) {
    return new MovimientoRequest(concepto, euros(importe), tipo, FECHA, sobre, List.of(coberturas));
  }

  private static CoberturaMovimientoRequest cobertura(Long sobre, String importe) {
    return new CoberturaMovimientoRequest(sobre, euros(importe));
  }

  private ResultActions editar(Long movimiento, MovimientoRequest cuerpo) throws Exception {
    return enviar(put(MOVIMIENTOS + "/{id}", movimiento), cuerpo);
  }

  private ResultActions enviar(MockHttpServletRequestBuilder peticion, Object cuerpo) throws Exception {
    return mvc.perform(peticion.header(HttpHeaders.AUTHORIZATION, autorizacion)
        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(cuerpo)));
  }

  private static BigDecimal euros(String importe) {
    return new BigDecimal(importe);
  }

  private record SobreArchivado(Long sobre, Long ingreso, Long gasto) {}

  private record Estado(
      List<Map<String, Object>> sobres,
      List<Map<String, Object>> recurrentes,
      List<Map<String, Object>> financieros,
      List<Map<String, Object>> presupuestarios,
      SaldosPresupuesto saldos) {}
}
