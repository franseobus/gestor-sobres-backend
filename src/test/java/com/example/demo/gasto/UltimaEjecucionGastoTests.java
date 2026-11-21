package com.example.demo.gasto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.flywaydb.core.Flyway;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.example.demo.gasto.dto.GastoRequest;
import com.example.demo.gasto.dto.GastoResponse;
import com.example.demo.movimiento.MovimientoService;
import com.example.demo.movimiento.TipoMovimiento;
import com.example.demo.movimiento.dto.MovimientoRequest;
import com.example.demo.seguridad.JwtService;
import com.example.demo.support.IsolatedPostgres;
import com.example.demo.support.RelojPruebas;
import com.example.demo.usuario.UsuarioService;
import com.example.demo.usuario.dto.RegistroUsuarioRequest;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@IsolatedPostgres
@Import(RelojPruebas.Configuracion.class)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class UltimaEjecucionGastoTests {

  private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
  private static final LocalDate OCTUBRE = LocalDate.of(2026, 10, 10);
  private static final LocalDate NOVIEMBRE = LocalDate.of(2026, 11, 10);
  private static final LocalDate DICIEMBRE = LocalDate.of(2026, 12, 10);
  private static final LocalDate ANTERIOR = NOVIEMBRE.plusDays(7);
  private static final LocalDate RECUPERACION = NOVIEMBRE.plusDays(9);
  private static final BigDecimal IMPORTE = new BigDecimal("40.00");
  private static final String NOMBRE = "Gasto sintético M1";
  private static final String API = "/api/gastos-recurrentes";

  @Autowired private UsuarioService usuarios;
  @Autowired private GastoService gastos;
  @Autowired private GastoRecurrenteEjecucionService ejecuciones;
  @Autowired private GastoRecurrenteEjecucionIntentoService intentos;
  @Autowired private MovimientoService movimientos;
  @Autowired private JdbcClient jdbc;
  @Autowired private RelojPruebas reloj;
  @Autowired private MockMvc mvc;
  @Autowired private JwtService jwt;
  @Autowired private ObjectMapper json;
  @Autowired private EntityManager entityManager;
  @Autowired private EntityManagerFactory entityManagerFactory;
  @Autowired private PlatformTransactionManager transacciones;
  @Autowired private PostgreSQLContainer postgres;

  private Titular usuario;

  @BeforeEach
  void prepararTitularSintetico() {
    usuario = crearTitular();
  }

  @Test
  void primeraEjecucionSatisfactoriaSeExponeEnElDetalle() throws Exception {
    Gasto gasto = crearGasto(usuario, NOVIEMBRE);
    assertThat(ultimaEnColumna(gasto.id())).isNull();
    assertThat(detalle(usuario, gasto.id()).ultimaEjecucion()).isNull();
    aportar(gasto, "40", NOVIEMBRE);
    Long obligacion = generar(gasto, NOVIEMBRE);
    LocalDate registro = NOVIEMBRE.plusDays(4);

    assertThat(enFecha(registro, () -> ejecuciones.procesarEjecucionesPendientes(usuario.id(), registro)))
        .isOne();

    comprobarEjecucion(gasto, obligacion, NOVIEMBRE, registro, 1);
    comprobarRegistroDelCargo(obligacion, registro);
    assertThat(detalle(usuario, gasto.id()).ultimaEjecucion()).isEqualTo(registro);
  }

  @Test
  void recuperarUnGastoSinFondosExponeElRegistroYConservaLaFechaEconomica() throws Exception {
    Gasto gasto = crearGasto(usuario, NOVIEMBRE);
    Long obligacion = generar(gasto, NOVIEMBRE);

    assertThat(enFecha(NOVIEMBRE, () -> ejecuciones.procesarEjecucionesPendientes(usuario.id(), NOVIEMBRE)))
        .isZero();
    comprobarFalloPorFondos(obligacion, NOVIEMBRE);
    assertThat(cargos(gasto)).isEmpty();
    assertThat(detalle(usuario, gasto.id()).ultimaEjecucion()).isNull();

    aportar(gasto, "40", RECUPERACION);
    assertThat(enFecha(RECUPERACION, () -> ejecuciones.procesarEjecucionesPendientes(usuario.id(), RECUPERACION)))
        .isOne();

    comprobarEjecucion(gasto, obligacion, NOVIEMBRE, RECUPERACION, 2);
    comprobarRegistroDelCargo(obligacion, RECUPERACION);
    assertThat(historial(obligacion)).containsExactly(
        new Intento("FALLIDO", instante(NOVIEMBRE)), new Intento("EJECUTADO", instante(RECUPERACION)));
    assertThat(detalle(usuario, gasto.id()).ultimaEjecucion()).isEqualTo(RECUPERACION);
  }

  @Test
  void unFalloPosteriorConservaLaUltimaEjecucionSatisfactoria() throws Exception {
    Gasto gasto = crearGasto(usuario, NOVIEMBRE);
    prepararExitoAnterior(gasto, NOVIEMBRE, ANTERIOR);
    Long pendiente = generar(gasto, DICIEMBRE);
    var cargosPrevios = cargos(gasto);

    assertThat(enFecha(DICIEMBRE, () -> ejecuciones.procesarEjecucionesPendientes(usuario.id(), DICIEMBRE)))
        .isZero();

    comprobarFalloPorFondos(pendiente, DICIEMBRE);
    assertThat(cargos(gasto)).isEqualTo(cargosPrevios);
    assertThat(ultimaEnColumna(gasto.id())).isEqualTo(ANTERIOR);
    assertThat(detalle(usuario, gasto.id()).ultimaEjecucion()).isEqualTo(ANTERIOR);
  }

  @Test
  void falloAntesDeConfirmarRevierteElCargoLaCoberturaElIntentoYLaUltimaEjecucion() throws Exception {
    Gasto gasto = crearGasto(usuario, NOVIEMBRE);
    prepararExitoAnterior(gasto, NOVIEMBRE, ANTERIOR);
    Long pendiente = generar(gasto, DICIEMBRE);
    // Fondos sin asignar que permitirán comprobar también el rollback de la cobertura.
    jdbc.sql("""
        INSERT INTO movimientos (usuario_id, tipo, importe, concepto, fecha)
        VALUES (:usuario, 'INGRESO', 40, 'Fondos M1 sin asignar', :fecha)
        """).param("usuario", usuario.id()).param("fecha", DICIEMBRE).update();
    Estado antes = estado(usuario);
    var fallo = new IllegalStateException("Fallo sintético antes del commit de M1");

    Throwable error = catchThrowable(() -> enFecha(DICIEMBRE, () -> {
      new TransactionTemplate(transacciones).executeWithoutResult(tx -> {
        assertThat(intentos.intentarEjecutar(pendiente, DICIEMBRE)).isTrue();
        entityManager.flush();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
          @Override
          public void beforeCommit(boolean soloLectura) {
            comprobarEjecucion(gasto, pendiente, DICIEMBRE, DICIEMBRE, 1);
            assertThat(jdbc.sql("""
                SELECT p.importe FROM movimientos_presupuesto p
                JOIN gastos_recurrentes_ejecuciones e ON e.movimiento_id = p.movimiento_id
                WHERE e.id = :id AND p.tipo = 'ASIGNACION' AND p.sobre_id = :sobre
                """).param("id", pendiente).param("sobre", gasto.sobre()).query(BigDecimal.class).list())
                .containsExactly(IMPORTE);
            throw fallo;
          }
        });
      });
      return null;
    }));

    assertThat(error).isSameAs(fallo);
    assertThat(estado(usuario)).isEqualTo(antes);
    assertThat(ultimaEnColumna(gasto.id())).isEqualTo(ANTERIOR);
    assertThat(detalle(usuario, gasto.id()).ultimaEjecucion()).isEqualTo(ANTERIOR);
  }

  @Test
  void registrarUnPeriodoHistoricoAvanzaLaFechaAunqueSuFechaEconomicaSeaAnterior() throws Exception {
    Gasto gasto = crearGasto(usuario, OCTUBRE);
    aportar(gasto, "80", OCTUBRE);
    Long actual = generar(gasto, NOVIEMBRE);
    Long historica = idObligacion(gasto, OCTUBRE);
    assertThat(enFecha(ANTERIOR, () -> intentos.intentarEjecutar(actual, ANTERIOR))).isTrue();
    comprobarEjecucion(gasto, actual, NOVIEMBRE, ANTERIOR, 1);
    comprobarRegistroDelCargo(actual, ANTERIOR);
    fijarFechaEnColumna(gasto.id(), ANTERIOR);

    assertThat(enFecha(RECUPERACION, () -> intentos.intentarEjecutar(historica, RECUPERACION))).isTrue();

    comprobarEjecucion(gasto, historica, OCTUBRE, RECUPERACION, 1);
    comprobarRegistroDelCargo(historica, RECUPERACION);
    assertThat(cargos(gasto)).hasSize(2);
    assertThat(detalle(usuario, gasto.id()).ultimaEjecucion()).isEqualTo(RECUPERACION);
  }

  @Test
  void reintentarUnaObligacionEjecutadaNoCambiaLaFechaNiDuplicaElCargo() throws Exception {
    Gasto gasto = crearGasto(usuario, NOVIEMBRE);
    Long ejecutada = prepararExitoAnterior(gasto, NOVIEMBRE, ANTERIOR);
    Estado antes = estado(usuario);
    LocalDate reintento = RECUPERACION.plusDays(1);

    assertThat(enFecha(reintento, () -> intentos.intentarEjecutar(ejecutada, reintento))).isFalse();
    assertThat(enFecha(reintento, () -> ejecuciones.procesarEjecucionesPendientes(usuario.id(), reintento)))
        .isZero();

    assertThat(estado(usuario)).isEqualTo(antes);
    assertThat(detalle(usuario, gasto.id()).ultimaEjecucion()).isEqualTo(ANTERIOR);
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void historialAcreditadoPreexistenteDebeVerseAunqueLaColumnaSeaNulaOAntigua(boolean antigua) throws Exception {
    Gasto gasto = crearGasto(usuario, NOVIEMBRE);
    Long obligacion = prepararExitoAnterior(gasto, NOVIEMBRE, RECUPERACION);
    LocalDate valorLegado = antigua ? NOVIEMBRE : null;
    fijarFechaEnColumna(gasto.id(), valorLegado);

    comprobarEjecucion(gasto, obligacion, NOVIEMBRE, RECUPERACION, 1);
    assertThat(detalle(usuario, gasto.id()).ultimaEjecucion()).isEqualTo(RECUPERACION);
  }

  @Test
  void listadosYDetalleUsanSoloLasEjecucionesDelGastoYSuTitular() throws Exception {
    Gasto primero = crearGasto(usuario, NOVIEMBRE);
    Gasto segundo = crearGasto(usuario, NOVIEMBRE);
    Titular otro = crearTitular();
    Gasto ajeno = crearGasto(otro, NOVIEMBRE);
    LocalDate fechaSegundo = RECUPERACION.plusDays(2);
    LocalDate fechaAjeno = RECUPERACION.plusDays(4);
    // Los gastos tienen el mismo nombre, importe y calendario.
    ejecutarConFondos(primero, NOVIEMBRE, RECUPERACION);
    ejecutarConFondos(segundo, NOVIEMBRE, fechaSegundo);
    ejecutarConFondos(ajeno, NOVIEMBRE, fechaAjeno);

    mvc.perform(get(API + "/{id}", ajeno.id()).header(HttpHeaders.AUTHORIZATION, autorizacion(usuario)))
        .andExpect(status().isNotFound());
    var visibles = listar(usuario, API);
    assertThat(visibles).extracting(GastoResponse::id).containsExactlyInAnyOrder(primero.id(), segundo.id());
    var porSobre = listar(usuario, API + "/sobre/" + primero.sobre());
    assertThat(porSobre).extracting(GastoResponse::id).containsExactly(primero.id());
    var visiblesDelOtro = listar(otro, API);
    assertThat(visiblesDelOtro).extracting(GastoResponse::id).containsExactly(ajeno.id());

    assertAll(
        () -> assertThat(fechaDelListado(visibles, primero.id())).isEqualTo(RECUPERACION),
        () -> assertThat(fechaDelListado(visibles, segundo.id())).isEqualTo(fechaSegundo),
        () -> assertThat(porSobre.getFirst().ultimaEjecucion()).isEqualTo(RECUPERACION),
        () -> assertThat(visiblesDelOtro.getFirst().ultimaEjecucion()).isEqualTo(fechaAjeno));
  }

  @Test
  void reconciliarUnApuntePrevioNoConvierteElDiaDelEnlaceEnFechaDelCargo() throws Exception {
    Gasto gasto = crearGasto(usuario, OCTUBRE);
    prepararExitoAnterior(gasto, NOVIEMBRE, ANTERIOR);
    Long historica = idObligacion(gasto, OCTUBRE);
    aportar(gasto, "40", OCTUBRE);
    Long previo = insertarCargoHistorico(gasto, OCTUBRE, OCTUBRE.plusDays(2));
    var cargosPrevios = cargos(gasto);

    assertThat(enFecha(RECUPERACION, () -> intentos.intentarEjecutar(historica, RECUPERACION))).isTrue();

    assertThat(obligacion(historica).estado()).isEqualTo("EJECUTADO");
    assertThat(obligacion(historica).movimientoId()).isEqualTo(previo);
    assertThat(cargos(gasto)).isEqualTo(cargosPrevios);
    // El cargo de octubre es válido, pero su registro es anterior al del cargo de noviembre.
    assertThat(detalle(usuario, gasto.id()).ultimaEjecucion()).isEqualTo(ANTERIOR);
  }

  @Test
  void unaEjecucionLegadaSinFechaDeConfirmacionUsaElRegistroDelCargoAcreditado() throws Exception {
    Gasto gasto = crearGasto(usuario, NOVIEMBRE);
    Long historica = generar(gasto, NOVIEMBRE);
    aportar(gasto, "40", NOVIEMBRE);
    Long cargo = insertarCargoHistorico(gasto, NOVIEMBRE, RECUPERACION);
    jdbc.sql("""
        UPDATE gastos_recurrentes_ejecuciones SET estado = 'EJECUTADO', movimiento_id = :cargo
        WHERE id = :id
        """).param("cargo", cargo).param("id", historica).update();

    assertThat(obligacion(historica).fechaEjecucion()).isNull();
    assertThat(historial(historica)).isEmpty();
    assertThat(cargos(gasto)).singleElement().satisfies(m -> assertThat(m.fecha()).isEqualTo(NOVIEMBRE));
    assertThat(detalle(usuario, gasto.id()).ultimaEjecucion()).isEqualTo(RECUPERACION);
  }

  @Test
  void unaObligacionEnRevisionOCanceladaNoSeTrataComoExito() throws Exception {
    Gasto gasto = crearGasto(usuario, NOVIEMBRE);
    prepararExitoAnterior(gasto, NOVIEMBRE, ANTERIOR);
    Long revision = generar(gasto, DICIEMBRE);
    jdbc.sql("UPDATE gastos_recurrentes_ejecuciones SET nombre = NULL WHERE id = :id")
        .param("id", revision).update();
    assertThat(enFecha(DICIEMBRE, () -> intentos.intentarEjecutar(revision, DICIEMBRE))).isFalse();
    LocalDate enero = DICIEMBRE.plusMonths(1);
    Long cancelada = generar(gasto, enero);
    // Fixture del estado terminal que conserva la baja de un sobre en A7.
    jdbc.sql("""
        UPDATE gastos_recurrentes_ejecuciones SET estado = 'CANCELADO', fecha_cancelacion = :fecha WHERE id = :id
        """).param("fecha", instante(enero)).param("id", cancelada).update();
    aportar(gasto, "80", enero);
    Estado antes = estado(usuario);

    assertThat(enFecha(enero, () -> intentos.intentarEjecutar(revision, enero))).isFalse();
    assertThat(enFecha(enero, () -> intentos.intentarEjecutar(cancelada, enero))).isFalse();

    assertThat(obligacion(revision).estado()).isEqualTo("PENDIENTE_REVISION");
    assertThat(obligacion(cancelada).estado()).isEqualTo("CANCELADO");
    assertThat(estado(usuario)).isEqualTo(antes);
    assertThat(detalle(usuario, gasto.id()).ultimaEjecucion()).isEqualTo(ANTERIOR);
  }

  @Test
  void elCargoOrdinarioRegistraElInstanteDelRelojDeAplicacion() {
    var gasto = crearGasto(usuario, NOVIEMBRE);
    aportar(gasto, "40", NOVIEMBRE);
    Long obligacion = generar(gasto, NOVIEMBRE);

    enFecha(RECUPERACION, () -> new TransactionTemplate(transacciones).execute(tx -> {
      assertThat(intentos.intentarEjecutar(obligacion, RECUPERACION)).isTrue();
      entityManager.flush();
      OffsetDateTime inicio = jdbc.sql("SELECT transaction_timestamp()").query(OffsetDateTime.class).single();
      assertThat(registroDelCargo(obligacion)).isEqualTo(instante(RECUPERACION)).isNotEqualTo(inicio);
      return null;
    }));
  }

  @Test
  void reconciliarElUnicoCargoConservaElRegistroOriginal() throws Exception {
    var gasto = crearGasto(usuario, NOVIEMBRE);
    Long obligacion = generar(gasto, NOVIEMBRE);
    aportar(gasto, "40", NOVIEMBRE);
    LocalDate original = NOVIEMBRE.plusDays(4);
    Long movimiento = insertarCargoHistorico(gasto, NOVIEMBRE, original);

    assertThat(enFecha(RECUPERACION, () -> intentos.intentarEjecutar(obligacion, RECUPERACION))).isTrue();
    comprobarEjecucion(gasto, obligacion, NOVIEMBRE, RECUPERACION, 1);
    assertThat(obligacion(obligacion).movimientoId()).isEqualTo(movimiento);
    assertThat(registroDelCargo(obligacion)).isEqualTo(instante(original));
    assertThat(cargos(gasto)).hasSize(1);
    Estado antes = estado(usuario);

    assertThat(detalle(usuario, gasto.id()).ultimaEjecucion()).isEqualTo(original);
    assertThat(estado(usuario)).isEqualTo(antes);
  }

  @Test
  void unaObligacionEjecutadaSinEnlaceNoAcreditaElCargoDelMismoPeriodo() throws Exception {
    var gasto = crearGasto(usuario, NOVIEMBRE);
    Long obligacion = generar(gasto, NOVIEMBRE);
    insertarCargoHistorico(gasto, NOVIEMBRE, RECUPERACION);
    jdbc.sql("UPDATE gastos_recurrentes_ejecuciones SET estado = 'EJECUTADO' WHERE id = :id")
        .param("id", obligacion).update();
    assertThat(obligacion(obligacion).movimientoId()).isNull();

    Estado antes = estado(usuario);
    assertThat(detalle(usuario, gasto.id()).ultimaEjecucion()).isNull();
    assertThat(estado(usuario)).isEqualTo(antes);
  }

  @ParameterizedTest
  @EnumSource(value = Contradiccion.class, names = {"TITULAR", "TIPO"}, mode = EnumSource.Mode.EXCLUDE)
  void unMovimientoVinculadoConEvidenciaContradictoriaNoAportaFecha(Contradiccion contradiccion) throws Exception {
    var gasto = crearGasto(usuario, NOVIEMBRE);
    ejecutarConFondos(gasto, NOVIEMBRE, ANTERIOR);
    LocalDate registro = DICIEMBRE.plusDays(2);
    Long obligacion = generar(gasto, DICIEMBRE);
    Long movimiento = insertarCargoHistorico(gasto, DICIEMBRE, registro);
    jdbc.sql("""
        UPDATE gastos_recurrentes_ejecuciones SET estado = 'EJECUTADO', movimiento_id = :movimiento
        WHERE id = :id
        """).param("movimiento", movimiento).param("id", obligacion).update();
    var cambio = switch (contradiccion) {
      case TITULAR -> jdbc.sql("UPDATE movimientos SET usuario_id = :valor WHERE id = :id")
          .param("valor", crearTitular().id());
      case TIPO -> jdbc.sql("UPDATE movimientos SET tipo = 'INGRESO' WHERE id = :id");
      case CONFIGURACION -> jdbc.sql("UPDATE movimientos SET gasto_recurrente_id = :valor WHERE id = :id")
          .param("valor", crearGasto(usuario, NOVIEMBRE).id());
      case PERIODO -> jdbc.sql("UPDATE movimientos SET periodo_recurrente = :valor WHERE id = :id")
          .param("valor", DICIEMBRE.plusMonths(1).withDayOfMonth(1));
      case SOBRE -> jdbc.sql("UPDATE movimientos SET sobre_id = :valor WHERE id = :id")
          .param("valor", crearSobre(usuario));
      case CONCEPTO -> jdbc.sql("UPDATE movimientos SET concepto = 'Concepto incompatible' WHERE id = :id");
      case IMPORTE -> jdbc.sql("UPDATE movimientos SET importe = 5 WHERE id = :id");
      case FECHA_ECONOMICA -> jdbc.sql("UPDATE movimientos SET fecha = :valor WHERE id = :id")
          .param("valor", DICIEMBRE.minusDays(1));
    };
    assertThat(cambio.param("id", movimiento).update()).isOne();
    assertThat(obligacion(obligacion).movimientoId()).isEqualTo(movimiento);
    Estado antes = estado(usuario);

    assertThat(detalle(usuario, gasto.id()).ultimaEjecucion()).isEqualTo(ANTERIOR);
    assertThat(estado(usuario)).isEqualTo(antes);
  }

  @Test
  void elValorLegadoPosteriorNoSeUsaNiComoRespaldoNiComoMaximo() throws Exception {
    var sinCargo = crearGasto(usuario, NOVIEMBRE);
    var conCargo = crearGasto(usuario, NOVIEMBRE);
    ejecutarConFondos(conCargo, NOVIEMBRE, ANTERIOR);
    fijarFechaEnColumna(sinCargo.id(), RECUPERACION);
    fijarFechaEnColumna(conCargo.id(), RECUPERACION);
    Estado antes = estado(usuario);

    assertAll(
        () -> assertThat(detalle(usuario, sinCargo.id()).ultimaEjecucion()).isNull(),
        () -> assertThat(detalle(usuario, conCargo.id()).ultimaEjecucion()).isEqualTo(ANTERIOR));
    assertThat(estado(usuario)).isEqualTo(antes);
  }

  @Test
  void altaDetalleListadosEdicionYBajaCompartenLaReglaSinAlterarElHistorial() throws Exception {
    var alta = mvc.perform(post(API).header(HttpHeaders.AUTHORIZATION, autorizacion(usuario))
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(
                new GastoRequest(NOMBRE, IMPORTE, (short) 10, crearSobre(usuario)))))
        .andExpect(status().isCreated()).andReturn().getResponse();
    GastoResponse creado = json.readValue(alta.getContentAsByteArray(), GastoResponse.class);
    assertThat(creado.ultimaEjecucion()).isNull();
    fijarAltaDePrueba(creado.id(), NOVIEMBRE);
    var gasto = new Gasto(usuario, creado.id(), creado.sobreId());
    ejecutarConFondos(gasto, NOVIEMBRE, ANTERIOR);
    fijarFechaEnColumna(gasto.id(), RECUPERACION);
    Estado antes = estado(usuario);
    Long nuevoSobre = crearSobre(usuario);
    var cambio = new GastoRequest("Nombre corregido M1", BigDecimal.TEN, (short) 12, nuevoSobre);

    GastoResponse editado = enFecha(RECUPERACION, () -> {
      try {
        var respuesta = mvc.perform(put(API + "/{id}", gasto.id())
                .header(HttpHeaders.AUTHORIZATION, autorizacion(usuario))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(cambio)))
            .andExpect(status().isOk()).andReturn().getResponse();
        return json.readValue(respuesta.getContentAsByteArray(), GastoResponse.class);
      } catch (Exception e) {
        throw new AssertionError("No se pudo editar el gasto sintético", e);
      }
    });
    assertThat(editado.nombre()).isEqualTo(cambio.nombre());
    assertThat(editado.sobreId()).isEqualTo(nuevoSobre);
    var detalle = detalle(usuario, gasto.id());
    var general = listar(usuario, API);
    var porSobre = listar(usuario, API + "/sobre/" + nuevoSobre);
    assertThat(listar(usuario, API + "/sobre/" + gasto.sobre())).isEmpty();
    var baja = enFecha(RECUPERACION, () -> {
      try {
        var respuesta = mvc.perform(patch(API + "/{id}/desactivar", gasto.id())
                .header(HttpHeaders.AUTHORIZATION, autorizacion(usuario)))
            .andExpect(status().isOk()).andReturn().getResponse();
        return json.readValue(respuesta.getContentAsByteArray(), GastoResponse.class);
      } catch (Exception e) {
        throw new AssertionError("No se pudo desactivar el gasto sintético", e);
      }
    });
    assertThat(baja.activo()).isFalse();
    assertThat(listar(usuario, API)).isEmpty();
    mvc.perform(get(API + "/{id}", gasto.id()).header(HttpHeaders.AUTHORIZATION, autorizacion(usuario)))
        .andExpect(status().isNotFound());
    Estado despues = estado(usuario);
    assertThat(despues.obligaciones()).isEqualTo(antes.obligaciones());
    assertThat(despues.intentos()).isEqualTo(antes.intentos());
    assertThat(despues.movimientos()).isEqualTo(antes.movimientos());
    assertThat(despues.presupuesto()).isEqualTo(antes.presupuesto());
    assertThat(despues.notificaciones()).isEqualTo(antes.notificaciones());
    assertThat(ultimaEnColumna(gasto.id())).isEqualTo(RECUPERACION);
    assertThat(List.of(editado, detalle, general.getFirst(), porSobre.getFirst(), baja))
        .extracting(GastoResponse::ultimaEjecucion).containsOnly(ANTERIOR);
  }

  @Test
  void losDosListadosMantienenElNumeroDeConsultasAlCrecerElNumeroDeGastos() {
    Gasto inicial = crearGasto(usuario, NOVIEMBRE);
    ejecutarConFondos(inicial, NOVIEMBRE, ANTERIOR);
    var estadisticas = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    boolean activadas = estadisticas.isStatisticsEnabled();
    estadisticas.setStatisticsEnabled(true);
    try {
      long antes = estadisticas.getPrepareStatementCount();
      assertThat(gastos.listarGastos(usuario.id())).hasSize(1);
      long generalUno = estadisticas.getPrepareStatementCount() - antes;
      antes = estadisticas.getPrepareStatementCount();
      assertThat(gastos.listarGastosPorSobre(usuario.id(), inicial.sobre())).hasSize(1);
      long porSobreUno = estadisticas.getPrepareStatementCount() - antes;

      ejecutarConFondos(crearGasto(usuario, NOVIEMBRE), NOVIEMBRE, ANTERIOR);
      ejecutarConFondos(crearGasto(usuario, NOVIEMBRE), NOVIEMBRE, ANTERIOR);
      ejecutarConFondos(crearGasto(usuario, NOVIEMBRE, inicial.sobre()), NOVIEMBRE, ANTERIOR);

      antes = estadisticas.getPrepareStatementCount();
      var listado = gastos.listarGastos(usuario.id());
      long generalVarios = estadisticas.getPrepareStatementCount() - antes;
      antes = estadisticas.getPrepareStatementCount();
      var porSobre = gastos.listarGastosPorSobre(usuario.id(), inicial.sobre());
      long porSobreVarios = estadisticas.getPrepareStatementCount() - antes;
      assertAll(
          () -> assertThat(generalVarios).as("Consultas del listado general").isEqualTo(generalUno).isPositive(),
          () -> assertThat(porSobreVarios).as("Consultas del listado por sobre").isEqualTo(porSobreUno).isPositive(),
          () -> assertThat(listado).hasSize(4).extracting(GastoResponse::ultimaEjecucion).containsOnly(ANTERIOR),
          () -> assertThat(porSobre).hasSize(2).extracting(GastoResponse::ultimaEjecucion).containsOnly(ANTERIOR));
    } finally {
      estadisticas.setStatisticsEnabled(activadas);
    }
  }

  @Test
  void unCargoConfirmadoDeMadrugadaEnMadridCuentaAunqueLaJvmSigaEnElDiaAnterior() throws Exception {
    var gasto = crearGasto(usuario, NOVIEMBRE);
    aportar(gasto, "40", NOVIEMBRE);
    Long obligacion = generar(gasto, NOVIEMBRE);
    OffsetDateTime horaUtc = NOVIEMBRE.atTime(0, 5).atZone(MADRID).toOffsetDateTime()
        .withOffsetSameInstant(ZoneOffset.UTC);
    assertThat(horaUtc.toLocalDate()).isEqualTo(NOVIEMBRE.minusDays(1));

    assertThat(enHora(horaUtc, () -> intentos.intentarEjecutar(obligacion, NOVIEMBRE))).isTrue();
    var confirmada = obligacion(obligacion);
    assertThat(confirmada).isEqualTo(new Obligacion(
        "EJECUTADO", 1, NOVIEMBRE, horaUtc, horaUtc, confirmada.movimientoId()));
    assertThat(cargos(gasto)).containsExactly(new Cargo(confirmada.movimientoId(), NOVIEMBRE, IMPORTE));
    assertThat(historial(obligacion)).containsExactly(new Intento("EJECUTADO", horaUtc));
    assertThat(registroDelCargo(obligacion)).isEqualTo(horaUtc);
    assertThat(detalle(usuario, gasto.id()).ultimaEjecucion()).isEqualTo(NOVIEMBRE);
  }

  @ParameterizedTest
  @ValueSource(strings = {"\t\t", "\n\r", "\u001c", "\u1680\u2003", "\u2028\u2029", "\u3000"})
  void unSnapshotCuyoNombreEsBlancoParaJavaNoAcreditaUnCargo(String nombre) throws Exception {
    assertThat(nombre.isBlank()).isTrue();
    var gasto = crearGasto(usuario, NOVIEMBRE);
    prepararCargoConNombre(gasto, nombre);

    assertThat(detalle(usuario, gasto.id()).ultimaEjecucion()).isNull();
  }

  @ParameterizedTest
  @ValueSource(strings = {"\u00a0", "\u2007", "\u202f"})
  void losEspaciosDeNoSeparacionQueJavaConsideraTextoNoSeRechazan(String nombre) throws Exception {
    assertThat(nombre.isBlank()).isFalse();
    var gasto = crearGasto(usuario, NOVIEMBRE);
    prepararCargoConNombre(gasto, nombre);

    assertThat(detalle(usuario, gasto.id()).ultimaEjecucion()).isEqualTo(RECUPERACION);
  }

  @ParameterizedTest
  @ValueSource(strings = {"CANCELADO", "PENDIENTE_REVISION"})
  void elEstadoExcluyeLaObligacionAunqueSuMovimientoVinculadoSeaCompatible(String estado) throws Exception {
    var gasto = crearGasto(usuario, NOVIEMBRE);
    Long obligacion = generar(gasto, NOVIEMBRE);
    Long movimiento = insertarCargoHistorico(gasto, NOVIEMBRE, RECUPERACION);
    vincularCargoDePrueba(obligacion, movimiento, estado);
    assertThat(obligacion(obligacion).estado()).isEqualTo(estado);
    assertThat(obligacion(obligacion).movimientoId()).isEqualTo(movimiento);
    assertThat(cargos(gasto)).containsExactly(new Cargo(movimiento, NOVIEMBRE, IMPORTE));
    Estado antes = estado(usuario);

    assertThat(detalle(usuario, gasto.id()).ultimaEjecucion()).isNull();
    assertThat(estado(usuario)).isEqualTo(antes);
  }

  @Test
  void laApiDistingueLosCargosAcreditadosYContradictoriosRealmenteMigradosDesdeV9() {
    String esquema = "m1_historial_v9";
    String url = postgres.getJdbcUrl();
    var datos = new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + esquema,
        postgres.getUsername(), postgres.getPassword());
    var migraciones = Flyway.configure().dataSource(datos).schemas(esquema).defaultSchema(esquema);
    var sql = new JdbcTemplate(datos);
    migraciones.target("9").load().migrate();
    sql.execute("""
        INSERT INTO usuarios (id, nombre, email, contrasena)
        VALUES (1, 'Titular M1 legado', 'historial-m1@example.test', 'sintetica-m1');
        INSERT INTO sobres (id, usuario_id, nombre) VALUES (1, 1, 'Sobre histórico'), (2, 1, 'Sobre actual');
        INSERT INTO gastos_recurrentes (id, usuario_id, sobre_id, nombre, importe, dia_mes, fecha_creacion) VALUES
            (1, 1, 2, 'Configuración actual', 80, 7, '2024-12-20'),
            (2, 1, 2, 'Configuración sin evidencia', 70, 8, '2024-12-20');
        INSERT INTO movimientos
            (id, usuario_id, sobre_id, tipo, concepto, importe, fecha, gasto_recurrente_id,
             periodo_recurrente, fecha_creacion) VALUES
            (1, 1, 1, 'GASTO', 'Cargo acreditado', 35, '2025-01-05', 1, '2025-01-01', '2025-01-11 10:00'),
            (2, 1, 1, 'GASTO', 'Cargo contradictorio', 40, '2025-02-20', 1, '2025-02-01', '2025-02-10 10:00');
        INSERT INTO gastos_recurrentes_ejecuciones
            (id, gasto_recurrente_id, periodo, fecha_programada, estado, fecha_ejecucion, movimiento_id) VALUES
            (1, 1, '2025-01-01', '2025-01-05', 'EJECUTADO', '2025-01-13 10:00', 1),
            (2, 1, '2025-02-01', '2025-02-05', 'EJECUTADO', '2025-02-10 10:00', 2),
            (3, 2, '2025-01-01', '2025-01-05', 'EJECUTADO', NULL, NULL);
        """);
    migraciones.target("14").load().migrate();
    sql.update("""
        UPDATE gastos_recurrentes_ejecuciones SET nombre = 'Cargo contradictorio', importe = 40, sobre_id = 1
        WHERE id = 2
        """);
    migraciones.target("15").load().migrate();
    migraciones.target("16").load().migrate();
    var legado = new Titular(1L, "historial-m1@example.test");

    new TransactionTemplate(transacciones).executeWithoutResult(tx -> {
      jdbc.sql("SET LOCAL search_path TO " + esquema).update();
      assertThat(jdbc.sql("SELECT current_schema()").query(String.class).single()).isEqualTo(esquema);
      assertThat(jdbc.sql("SELECT nombre FROM gastos_recurrentes_ejecuciones WHERE id = 1")
          .query(String.class).single()).isEqualTo("Cargo acreditado");
      assertThat(jdbc.sql("""
          SELECT ejecucion_gasto_id FROM notificaciones WHERE tipo = 'OBLIGACION_RECURRENTE_REVISION'
          """).query(Long.class).list()).containsExactlyInAnyOrder(2L, 3L);
      assertThat(jdbc.sql("SELECT estado FROM gastos_recurrentes_ejecuciones WHERE id = 2")
          .query(String.class).single()).isEqualTo("EJECUTADO");
      Estado antes = estado(legado);

      assertAll(
          () -> assertThat(detalle(legado, 1L).ultimaEjecucion()).isEqualTo(LocalDate.of(2025, 1, 11)),
          () -> assertThat(detalle(legado, 2L).ultimaEjecucion()).isNull(),
          () -> assertThat(fechaDelListado(listar(legado, API), 1L)).isEqualTo(LocalDate.of(2025, 1, 11)),
          () -> assertThat(estado(legado)).isEqualTo(antes));
    });
  }

  private void prepararCargoConNombre(Gasto gasto, String nombre) {
    Long obligacion = generar(gasto, NOVIEMBRE);
    Long movimiento = insertarCargoHistorico(gasto, NOVIEMBRE, RECUPERACION);
    assertThat(jdbc.sql("UPDATE gastos_recurrentes_ejecuciones SET nombre = :nombre WHERE id = :id")
        .param("nombre", nombre).param("id", obligacion).update()).isOne();
    assertThat(jdbc.sql("UPDATE movimientos SET concepto = :nombre WHERE id = :id")
        .param("nombre", nombre).param("id", movimiento).update()).isOne();
    vincularCargoDePrueba(obligacion, movimiento, "EJECUTADO");
  }

  private void vincularCargoDePrueba(Long obligacion, Long movimiento, String estado) {
    assertThat(jdbc.sql("""
        UPDATE gastos_recurrentes_ejecuciones SET estado = :estado, movimiento_id = :movimiento WHERE id = :id
        """).param("estado", estado).param("movimiento", movimiento).param("id", obligacion).update()).isOne();
  }

  private Titular crearTitular() {
    String email = "m1-" + UUID.randomUUID() + "@example.test";
    Long id = usuarios.registrarUsuario(new RegistroUsuarioRequest("Titular M1", email, "contrasena-sintetica")).id();
    return new Titular(id, email);
  }

  private Gasto crearGasto(Titular titular, LocalDate primerPeriodo) {
    return crearGasto(titular, primerPeriodo, crearSobre(titular));
  }

  private Long crearSobre(Titular titular) {
    return jdbc.sql("""
        INSERT INTO sobres (usuario_id, nombre, presupuesto_mensual, prioridad, activo)
        VALUES (:usuario, 'Sobre M1', 100, 1, true) RETURNING id
        """).param("usuario", titular.id()).query(Long.class).single();
  }

  private Gasto crearGasto(Titular titular, LocalDate primerPeriodo, Long sobre) {
    Long id = enFecha(primerPeriodo.withDayOfMonth(1),
        () -> gastos.crearGasto(titular.id(), new GastoRequest(NOMBRE, IMPORTE, (short) 10, sobre)).id());
    return new Gasto(titular, id, sobre);
  }

  private void fijarAltaDePrueba(Long id, LocalDate primerPeriodo) {
    jdbc.sql("""
        UPDATE gastos_recurrentes SET fecha_creacion = :instante, fecha_alta_negocio = :fecha WHERE id = :id
        """).param("instante", instante(primerPeriodo.withDayOfMonth(1)))
        .param("fecha", primerPeriodo.withDayOfMonth(1)).param("id", id).update();
  }

  private void aportar(Gasto gasto, String importe, LocalDate fecha) {
    enFecha(fecha, () -> movimientos.crearMovimiento(gasto.titular().id(), new MovimientoRequest(
        "Fondos de prueba", new BigDecimal(importe), TipoMovimiento.INGRESO, fecha, gasto.sobre(), List.of())));
  }

  private Long generar(Gasto gasto, LocalDate fecha) {
    enFecha(fecha, () -> ejecuciones.generarObligaciones(gasto.titular().id(), fecha));
    return idObligacion(gasto, fecha);
  }

  private Long idObligacion(Gasto gasto, LocalDate periodo) {
    return jdbc.sql("SELECT id FROM gastos_recurrentes_ejecuciones WHERE gasto_recurrente_id = :gasto AND periodo = :mes")
        .param("gasto", gasto.id()).param("mes", periodo.withDayOfMonth(1)).query(Long.class).single();
  }

  private Long ejecutarConFondos(Gasto gasto, LocalDate programada, LocalDate fechaReal) {
    aportar(gasto, "40", programada);
    Long obligacion = generar(gasto, programada);
    assertThat(enFecha(fechaReal, () -> intentos.intentarEjecutar(obligacion, fechaReal))).isTrue();
    comprobarEjecucion(gasto, obligacion, programada, fechaReal, 1);
    comprobarRegistroDelCargo(obligacion, fechaReal);
    return obligacion;
  }

  private void comprobarRegistroDelCargo(Long obligacion, LocalDate fecha) {
    assertThat(registroDelCargo(obligacion)).isEqualTo(instante(fecha));
  }

  private OffsetDateTime registroDelCargo(Long obligacion) {
    return jdbc.sql("SELECT fecha_creacion FROM movimientos WHERE id = :id")
        .param("id", obligacion(obligacion).movimientoId()).query(OffsetDateTime.class).single();
  }

  private Long prepararExitoAnterior(Gasto gasto, LocalDate programada, LocalDate fechaReal) {
    Long obligacion = ejecutarConFondos(gasto, programada, fechaReal);
    // Simula una fecha anterior ya mantenida para probar su conservación independientemente de M1.
    fijarFechaEnColumna(gasto.id(), fechaReal);
    return obligacion;
  }

  private void fijarFechaEnColumna(Long gasto, LocalDate fecha) {
    assertThat(jdbc.sql("UPDATE gastos_recurrentes SET ultima_ejecucion = :fecha WHERE id = :id")
        .param("fecha", fecha, java.sql.Types.DATE).param("id", gasto).update()).isOne();
  }

  private LocalDate ultimaEnColumna(Long gasto) {
    return jdbc.sql("SELECT ultima_ejecucion FROM gastos_recurrentes WHERE id = :id")
        .param("id", gasto).query(LocalDate.class).optional().orElse(null);
  }

  private Long insertarCargoHistorico(Gasto gasto, LocalDate economica, LocalDate registro) {
    return jdbc.sql("""
        INSERT INTO movimientos (usuario_id, sobre_id, tipo, concepto, importe, fecha,
            gasto_recurrente_id, periodo_recurrente, fecha_creacion)
        VALUES (:usuario, :sobre, 'GASTO', :nombre, :importe, :fecha, :gasto, :periodo, :registro) RETURNING id
        """).param("usuario", gasto.titular().id()).param("sobre", gasto.sobre()).param("nombre", NOMBRE)
        .param("importe", IMPORTE).param("fecha", economica).param("gasto", gasto.id())
        .param("periodo", economica.withDayOfMonth(1)).param("registro", instante(registro)).query(Long.class).single();
  }

  private Obligacion obligacion(Long id) {
    return jdbc.sql("""
        SELECT estado, numero_intentos, fecha_programada, fecha_ejecucion, fecha_ultimo_intento, movimiento_id
        FROM gastos_recurrentes_ejecuciones WHERE id = :id
        """).param("id", id).query(Obligacion.class).single();
  }

  private List<Cargo> cargos(Gasto gasto) {
    return jdbc.sql("""
        SELECT id, fecha, importe FROM movimientos WHERE usuario_id = :usuario AND gasto_recurrente_id = :gasto
        ORDER BY id
        """).param("usuario", gasto.titular().id()).param("gasto", gasto.id()).query(Cargo.class).list();
  }

  private List<Intento> historial(Long obligacion) {
    return jdbc.sql("""
        SELECT resultado, fecha_intento FROM gastos_recurrentes_ejecuciones_intentos
        WHERE ejecucion_id = :id ORDER BY id
        """).param("id", obligacion).query(Intento.class).list();
  }

  private void comprobarEjecucion(Gasto gasto, Long id, LocalDate programada, LocalDate real, int numIntentos) {
    var confirmada = obligacion(id);
    assertThat(confirmada.movimientoId()).isNotNull();
    assertThat(confirmada).isEqualTo(new Obligacion(
        "EJECUTADO", numIntentos, programada, instante(real), instante(real), confirmada.movimientoId()));
    assertThat(cargos(gasto)).contains(new Cargo(confirmada.movimientoId(), programada, IMPORTE));
    assertThat(historial(id)).hasSize(numIntentos).last().isEqualTo(new Intento("EJECUTADO", instante(real)));
  }

  private void comprobarFalloPorFondos(Long id, LocalDate fecha) {
    var pendiente = obligacion(id);
    assertThat(pendiente.estado()).isEqualTo("PENDIENTE");
    assertThat(pendiente.numeroIntentos()).isOne();
    assertThat(pendiente.fechaUltimoIntento()).isEqualTo(instante(fecha));
    assertThat(pendiente.fechaEjecucion()).isNull();
    assertThat(pendiente.movimientoId()).isNull();
    assertThat(historial(id)).containsExactly(new Intento("FALLIDO", instante(fecha)));
    assertThat(jdbc.sql("SELECT ultimo_error FROM gastos_recurrentes_ejecuciones WHERE id = :id")
        .param("id", id).query(String.class).single()).contains("No hay saldo suficiente");
  }

  private GastoResponse detalle(Titular titular, Long gasto) throws Exception {
    var response = mvc.perform(get(API + "/{id}", gasto).header(HttpHeaders.AUTHORIZATION, autorizacion(titular)))
        .andExpect(status().isOk()).andReturn().getResponse();
    return json.readValue(response.getContentAsByteArray(), GastoResponse.class);
  }

  private List<GastoResponse> listar(Titular titular, String endpoint) throws Exception {
    var response = mvc.perform(get(endpoint).header(HttpHeaders.AUTHORIZATION, autorizacion(titular)))
        .andExpect(status().isOk()).andReturn().getResponse();
    return List.of(json.readValue(response.getContentAsByteArray(), GastoResponse[].class));
  }

  private static LocalDate fechaDelListado(List<GastoResponse> listado, Long id) {
    return listado.stream().filter(gasto -> gasto.id().equals(id)).findFirst().orElseThrow().ultimaEjecucion();
  }

  private Estado estado(Titular titular) {
    return new Estado(
        filas("SELECT * FROM gastos_recurrentes WHERE usuario_id = :usuario ORDER BY id", titular),
        filas("""
            SELECT e.* FROM gastos_recurrentes_ejecuciones e
            JOIN gastos_recurrentes g ON g.id = e.gasto_recurrente_id WHERE g.usuario_id = :usuario ORDER BY e.id
            """, titular),
        filas("""
            SELECT i.* FROM gastos_recurrentes_ejecuciones_intentos i
            JOIN gastos_recurrentes_ejecuciones e ON e.id = i.ejecucion_id
            JOIN gastos_recurrentes g ON g.id = e.gasto_recurrente_id WHERE g.usuario_id = :usuario ORDER BY i.id
            """, titular),
        filas("SELECT * FROM movimientos WHERE usuario_id = :usuario ORDER BY id", titular),
        filas("SELECT * FROM movimientos_presupuesto WHERE usuario_id = :usuario ORDER BY id", titular),
        filas("SELECT * FROM notificaciones WHERE usuario_id = :usuario ORDER BY id", titular));
  }

  private List<Map<String, Object>> filas(String sql, Titular titular) {
    return jdbc.sql(sql).param("usuario", titular.id()).query().listOfRows();
  }

  private <T> T enFecha(LocalDate fecha, Supplier<T> operacion) {
    return enHora(instante(fecha), operacion);
  }

  private <T> T enHora(OffsetDateTime hora, Supplier<T> operacion) {
    try (var alcance = reloj.fijar(hora.toInstant())) {
      return operacion.get();
    }
  }

  private static OffsetDateTime instante(LocalDate fecha) {
    return RelojPruebas.marcaMadrid(fecha.atTime(12, 30)).withOffsetSameInstant(ZoneOffset.UTC);
  }

  private String autorizacion(Titular titular) {
    return "Bearer " + jwt.generarToken(titular.id(), titular.email());
  }

  private record Titular(Long id, String email) {}
  enum Contradiccion { TITULAR, TIPO, CONFIGURACION, PERIODO, SOBRE, CONCEPTO, IMPORTE, FECHA_ECONOMICA }
  private record Gasto(Titular titular, Long id, Long sobre) {}
  private record Cargo(Long id, LocalDate fecha, BigDecimal importe) {}
  private record Intento(String resultado, OffsetDateTime fechaIntento) {}
  private record Obligacion(String estado, int numeroIntentos, LocalDate fechaProgramada,
                            OffsetDateTime fechaEjecucion, OffsetDateTime fechaUltimoIntento, Long movimientoId) {}
  private record Estado(List<Map<String, Object>> gastos, List<Map<String, Object>> obligaciones,
                        List<Map<String, Object>> intentos, List<Map<String, Object>> movimientos,
                        List<Map<String, Object>> presupuesto, List<Map<String, Object>> notificaciones) {}
}

@SpringBootTest(properties = "spring.flyway.target=17")
@IsolatedPostgres
@Import(RelojPruebas.Configuracion.class)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class UltimaEjecucionGastoV17Tests {

  @Autowired private ApplicationContext contexto;
  private UltimaEjecucionGastoTests escenario;

  @BeforeEach
  void prepararEscenarioHistorico() {
    escenario = new UltimaEjecucionGastoTests();
    contexto.getAutowireCapableBeanFactory().autowireBean(escenario);
    escenario.prepararTitularSintetico();
  }

  @ParameterizedTest
  @EnumSource(value = UltimaEjecucionGastoTests.Contradiccion.class, names = {"TITULAR", "TIPO"})
  void unMovimientoVinculadoConEvidenciaContradictoriaNoAportaFecha(UltimaEjecucionGastoTests.Contradiccion contradiccion) throws Exception {
    escenario.unMovimientoVinculadoConEvidenciaContradictoriaNoAportaFecha(contradiccion);
  }
}
