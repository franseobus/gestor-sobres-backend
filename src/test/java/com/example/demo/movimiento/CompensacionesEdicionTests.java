package com.example.demo.movimiento;

import static com.example.demo.movimiento.TipoMovimiento.GASTO;
import static com.example.demo.movimiento.TipoMovimiento.INGRESO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestReporter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import com.example.demo.exception.CoberturaInsuficienteException;
import com.example.demo.ingreso.IngresoService;
import com.example.demo.ingreso.dto.IngresoRequest;
import com.example.demo.movimiento.dto.CoberturaMovimientoRequest;
import com.example.demo.movimiento.dto.MovimientoRequest;
import com.example.demo.presupuesto.AsignacionMensualService;
import com.example.demo.presupuesto.MovimientoPresupuestoRepository;
import com.example.demo.presupuesto.MovimientoPresupuestoService;
import com.example.demo.presupuesto.dto.AsignarPresupuestoRequest;
import com.example.demo.presupuesto.dto.TransferirPresupuestoRequest;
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
class CompensacionesEdicionTests {

  @Autowired private UsuarioService usuarios;
  @Autowired private SobreService sobres;
  @Autowired private IngresoService ingresos;
  @Autowired private MovimientoService movimientos;
  @Autowired private MovimientoPresupuestoService presupuesto;
  @Autowired private MovimientoPresupuestoRepository partidas;
  @Autowired private AsignacionMensualService asignaciones;
  @Autowired private JdbcClient jdbc;
  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper json;
  @Autowired private JwtService jwt;
  @Autowired private PlatformTransactionManager transacciones;

  private Long usuario;
  private LocalDate fecha;
  private String token;

  @BeforeEach
  void prepararUsuarioSintetico() {
    String email = "compensaciones-" + UUID.randomUUID() + "@example.test";
    usuario = usuarios.registrarUsuario(new RegistroUsuarioRequest("Pruebas de compensación",
        email, "contrasena-sintetica")).id();
    token = jwt.generarToken(usuario, email);
    fecha = YearMonth.now(RelojPruebas.MADRID).atDay(1);
  }

  @Test
  void reducirUnGastoYaNeutralizadoNoDebeNecesitarLosFondosDeLaCoberturaOriginal() {
    Long sobre = crearSobre("Sobre vacío");
    crear(INGRESO, "100", null);
    Long gasto = crear(GASTO, "40", sobre);
    Estado original = consultarEstado();
    comprobarSaldos(original, "60", "60", Map.of(sobre, "0"));
    comprobarEfecto(original, gasto, Map.of(sobre, "40"));

    Estado primera = editar(gasto, solicitud(GASTO, "10", null), original);
    comprobarSaldos(primera, "90", "90", Map.of(sobre, "0"));
    comprobarEfecto(primera, gasto, Map.of());

    asignar(sobre, "90");
    Estado antes = consultarEstado();
    comprobarSaldos(antes, "90", "0", Map.of(sobre, "90"));
    assertThat(antes.independientes()).singleElement().satisfies(partida ->
        assertThat(partida.importe()).isEqualTo(euros("90")));

    var solicitud = solicitud(GASTO, "5", null);
    Throwable error = catchThrowable(() -> movimientos.actualizarMovimiento(usuario, gasto, solicitud));
    Estado despues = consultarEstado();

    assertAll(
        () -> assertThat(error).as("la segunda edición solo reduce el gasto sin sobre").isNull(),
        () -> comprobarSaldos(despues, "95", "5", Map.of(sobre, "90")),
        () -> comprobarEdicion(gasto, solicitud, antes, despues),
        () -> comprobarEfecto(despues, gasto, Map.of()),
        () -> assertThat(despues.vinculadas(gasto)).isEqualTo(antes.vinculadas(gasto)));
  }

  @Test
  void trasladarOtraVezUnGastoMixtoNoDebePedirFondosAlDonanteYaRestituido() {
    Long donante = crearSobre("Donante vigente");
    Long anterior = crearSobre("Donante ya restituido");
    Long primerDestino = crearSobre("Primer destino");
    Long segundoDestino = crearSobre("Segundo destino");
    Long reserva = crearSobre("Reserva independiente");
    crear(INGRESO, "70", donante);
    crear(INGRESO, "60", anterior);
    crear(INGRESO, "20", null);
    Long gasto = crear(GASTO, "50", primerDestino, cobertura(donante, "10"), cobertura(anterior, "20"));
    Estado original = consultarEstado();
    comprobarSaldos(original, "100", "0",
        Map.of(donante, "60", anterior, "40", primerDestino, "0", segundoDestino, "0", reserva, "0"));
    comprobarEfecto(original, gasto, Map.of(donante, "-10", anterior, "-20", primerDestino, "50"));

    Estado primera = editar(gasto, solicitud(GASTO, "30", segundoDestino, cobertura(donante, "10")), original);
    comprobarSaldos(primera, "120", "0",
        Map.of(donante, "60", anterior, "60", primerDestino, "0", segundoDestino, "0", reserva, "0"));
    comprobarEfecto(primera, gasto, Map.of(donante, "-10", segundoDestino, "30"));

    transferir(anterior, reserva, "60");
    Estado antes = consultarEstado();
    comprobarSaldos(antes, "120", "0",
        Map.of(donante, "60", anterior, "0", primerDestino, "0", segundoDestino, "0", reserva, "60"));
    var solicitud = solicitud(GASTO, "25", primerDestino, cobertura(donante, "5"));
    Throwable error = catchThrowable(() -> movimientos.actualizarMovimiento(usuario, gasto, solicitud));
    Estado segunda = consultarEstado();

    assertAll(
        () -> assertThat(error).as("el segundo donante ya fue restituido").isNull(),
        () -> comprobarSaldos(segunda, "125", "0",
            Map.of(donante, "65", anterior, "0", primerDestino, "0", segundoDestino, "0", reserva, "60")),
        () -> comprobarEdicion(gasto, solicitud, antes, segunda),
        () -> comprobarEfecto(segunda, gasto, Map.of(donante, "-5", primerDestino, "25")),
        () -> assertThat(nuevasVinculadas(antes, segunda, gasto)).noneMatch(p -> p.sobreId().equals(anterior)));
  }

  @Test
  void unaRetiradaYaRestituidaNoDebeExigirseDeNuevoAlCambiarElTipo() {
    Long donanteAnterior = crearSobre("Donante de la retirada original");
    Long donanteVigente = crearSobre("Donante nuevo");
    crear(INGRESO, "100", donanteAnterior);
    crear(INGRESO, "100", donanteVigente);
    Long gasto = crear(GASTO, "40", null, cobertura(donanteAnterior, "40"));
    Estado original = consultarEstado();
    comprobarEfecto(original, gasto, Map.of(donanteAnterior, "-40"));

    Estado ingreso = editar(gasto, solicitud(INGRESO, "30", null), original);
    comprobarSaldos(ingreso, "230", "30", Map.of(donanteAnterior, "100", donanteVigente, "100"));
    comprobarEfecto(ingreso, gasto, Map.of());
    transferir(donanteAnterior, donanteVigente, "100");

    Estado antes = consultarEstado();
    comprobarSaldos(antes, "230", "30", Map.of(donanteAnterior, "0", donanteVigente, "200"));
    var solicitud = solicitud(GASTO, "20", null, cobertura(donanteVigente, "20"));
    Throwable error = catchThrowable(() -> movimientos.actualizarMovimiento(usuario, gasto, solicitud));
    Estado despues = consultarEstado();

    assertAll(
        () -> assertThat(error).as("solo la nueva retirada de 20 es necesaria").isNull(),
        () -> comprobarSaldos(despues, "180", "0", Map.of(donanteAnterior, "0", donanteVigente, "180")),
        () -> comprobarEdicion(gasto, solicitud, antes, despues),
        () -> comprobarEfecto(despues, gasto, Map.of(donanteVigente, "-20")),
        () -> assertThat(nuevasVinculadas(antes, despues, gasto)).noneMatch(p -> p.sobreId().equals(donanteAnterior)));
  }

  @Test
  void alternarGastoIngresoYGastoSinSobreConservaLaAsignacionMensualIndependiente() {
    Long destino = crearSobre("Cubierto");
    Long mensual = crearSobre("Mensual independiente");
    crear(INGRESO, "200", null);
    presupuesto.asignarMensualmente(usuario, mensual, euros("30"), fecha);
    Long gasto = crear(GASTO, "40", destino);
    Estado original = consultarEstado();

    Estado ingreso = editar(gasto, solicitud(INGRESO, "25", destino), original);
    comprobarSaldos(ingreso, "225", "170", Map.of(destino, "25", mensual, "30"));
    comprobarEfecto(ingreso, gasto, Map.of());

    Estado nuevoGasto = editar(gasto, solicitud(GASTO, "60", destino), ingreso);
    comprobarSaldos(nuevoGasto, "140", "110", Map.of(destino, "0", mensual, "30"));
    comprobarEfecto(nuevoGasto, gasto, Map.of(destino, "60"));

    Estado sinSobre = editar(gasto, solicitud(GASTO, "15", null), nuevoGasto);
    comprobarSaldos(sinSobre, "185", "155", Map.of(destino, "0", mensual, "30"));
    comprobarEfecto(sinSobre, gasto, Map.of());

    assertAll(
        () -> comprobarVolumen("vuelta a gasto tras neutralizar 40", ingreso, nuevoGasto, gasto, "60"),
        () -> comprobarVolumen("traslado a dinero sin asignar", nuevoGasto, sinSobre, gasto, "60"));
  }

  @Test
  void unaReduccionRealmenteInvalidaConHistorialDeCoberturaReviertePorLaValidacionFinal() {
    Long cubierto = crearSobre("Sobre de la cobertura histórica");
    Long origen = crearSobre("Sobre donde ya se gastó el ingreso");
    crear(INGRESO, "200", null);
    Long movimiento = crear(GASTO, "40", cubierto);
    editar(movimiento, solicitud(INGRESO, "50", origen), consultarEstado());
    crear(GASTO, "45", origen);
    Estado antes = consultarEstado();
    comprobarSaldos(antes, "205", "200", Map.of(cubierto, "0", origen, "5"));
    comprobarEfecto(antes, movimiento, Map.of());

    Throwable error = catchThrowable(() ->
        movimientos.actualizarMovimiento(usuario, movimiento, solicitud(INGRESO, "40", origen)));

    assertAll(
        () -> comprobarConflicto(error, "No se puede editar el movimiento porque el saldo del sobre "
            + origen + " quedaría en negativo."),
        () -> assertThat(consultarEstado()).isEqualTo(antes));
  }

  @Test
  void siLaNuevaCoberturaEsInsuficienteSeRevierteLaNeutralizacionVigente() {
    Long sobre = crearSobre("Sobre cubierto");
    Long reserva = crearSobre("Reserva independiente");
    crear(INGRESO, "100", null);
    Long gasto = crear(GASTO, "40", sobre);
    asignar(reserva, "60");
    Estado antes = consultarEstado();
    comprobarSaldos(antes, "60", "0", Map.of(sobre, "0", reserva, "60"));
    comprobarEfecto(antes, gasto, Map.of(sobre, "40"));

    Throwable error = catchThrowable(() ->
        movimientos.actualizarMovimiento(usuario, gasto, solicitud(GASTO, "110", sobre)));

    assertAll(
        () -> assertThat(error).isInstanceOfSatisfying(CoberturaInsuficienteException.class, falta -> {
          assertThat(falta.getSaldoSobre()).isEqualByComparingTo("0");
          assertThat(falta.getSaldoSinAsignar()).isEqualByComparingTo("40");
          assertThat(falta.getImportePendiente()).isEqualByComparingTo("70");
        }),
        () -> assertThat(consultarEstado()).isEqualTo(antes));
  }

  @Test
  void unFalloAntesDelCommitRevierteLaNeutralizacionYLaNuevaCoberturaYaEscritas() {
    Long donanteAnterior = crearSobre("Donante anterior");
    Long donanteNuevo = crearSobre("Donante nuevo");
    Long origen = crearSobre("Destino anterior");
    Long destino = crearSobre("Destino nuevo");
    crear(INGRESO, "100", donanteAnterior);
    crear(INGRESO, "100", donanteNuevo);
    crear(INGRESO, "20", null);
    Long gasto = crear(GASTO, "50", origen, cobertura(donanteAnterior, "30"));
    transferir(donanteAnterior, donanteNuevo, "10");
    Estado antes = consultarEstado();
    comprobarSaldos(antes, "170", "0",
        Map.of(donanteAnterior, "60", donanteNuevo, "110", origen, "0", destino, "0"));
    var solicitud = solicitud(GASTO, "60", destino, cobertura(donanteNuevo, "40"));
    var fallo = new IllegalStateException("Fallo de prueba antes de confirmar la edición de A8");

    Throwable error = catchThrowable(() -> new TransactionTemplate(transacciones).executeWithoutResult(estado -> {
      movimientos.actualizarMovimiento(usuario, gasto, solicitud);
      TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
        @Override
        public void beforeCommit(boolean soloLectura) {
          // JDBC comprueba las escrituras en la propia transacción sin provocar un flush de JPA.
          var financieras = consultarFilasFinancieras();
          assertThat(financieras).extracting(fila -> fila.get("id"))
              .containsExactlyElementsOf(antes.financieros().stream().map(fila -> fila.get("id")).toList());
          assertThat(financieras).filteredOn(fila -> gasto.equals(fila.get("id"))).singleElement()
              .satisfies(fila -> assertThat(fila).containsEntry("importe", euros("60"))
                  .containsEntry("sobre_id", destino).containsEntry("concepto", solicitud.concepto()));

          assertThat(consultarFilasPresupuestarias()).containsAll(antes.partidas())
              .filteredOn(partida -> !antes.partidas().contains(partida))
              .allSatisfy(partida -> assertThat(partida.movimientoId()).isEqualTo(gasto))
              .extracting(Partida::tipo, Partida::sobreId, Partida::importe)
              .containsExactlyInAnyOrder(
                  tuple("TRANSFERENCIA", origen, euros("-30")),
                  tuple("TRANSFERENCIA", donanteAnterior, euros("30")),
                  tuple("RETIRADA", origen, euros("-20")),
                  tuple("ASIGNACION", destino, euros("20")),
                  tuple("TRANSFERENCIA", donanteNuevo, euros("-40")),
                  tuple("TRANSFERENCIA", destino, euros("40")));
          throw fallo;
        }
      });
    }));

    assertAll(
        () -> assertThat(error).isSameAs(fallo),
        () -> assertThat(consultarEstado()).as("filas y saldos después del rollback").isEqualTo(antes));
  }

  @Test
  void lasTransferenciasDeNeutralizacionConservanLaParejaDePartidasPorOperacion() {
    Long donanteA = crearSobre("Donante A");
    Long donanteB = crearSobre("Donante B");
    Long destino = crearSobre("Destino cubierto");
    crear(INGRESO, "100", donanteA);
    crear(INGRESO, "100", donanteB);
    crear(INGRESO, "20", null);
    Long gasto = crear(GASTO, "70", destino, cobertura(donanteA, "30"), cobertura(donanteB, "20"));
    Estado antes = consultarEstado();

    Estado despues = editar(gasto, solicitud(GASTO, "10", null), antes);

    var ids = nuevasVinculadas(antes, despues, gasto).stream()
        .filter(partida -> "TRANSFERENCIA".equals(partida.tipo()))
        .map(Partida::operacionId).distinct().toList();
    assertThat(ids).hasSize(2);
    var operaciones = ids.stream()
        .map(id -> despues.partidas().stream().filter(partida -> id.equals(partida.operacionId())).toList())
        .toList();
    assertThat(operaciones).satisfiesExactlyInAnyOrder(
        operacion -> comprobarTransferenciaDeNeutralizacion(operacion, gasto, destino, donanteA, "30"),
        operacion -> comprobarTransferenciaDeNeutralizacion(operacion, gasto, destino, donanteB, "20"));
    comprobarEfecto(despues, gasto, Map.of());
    comprobarSaldos(despues, "210", "10", Map.of(donanteA, "100", donanteB, "100", destino, "0"));
  }

  private static void comprobarTransferenciaDeNeutralizacion(
      List<Partida> operacion, Long gasto, Long origen, Long destino, String importe) {
    assertThat(operacion).allSatisfy(partida -> {
      assertThat(partida.movimientoId()).isEqualTo(gasto);
      assertThat(partida.tipo()).isEqualTo("TRANSFERENCIA");
    }).extracting(Partida::sobreId, Partida::importe)
        .containsExactlyInAnyOrder(tuple(origen, euros(importe).negate()), tuple(destino, euros(importe)));
  }

  @Test
  void editarConceptoYFechaVariasVecesNoVuelveACompensarPartidasNeutralizadas() {
    Long sobre = crearSobre("Cubierto");
    crear(INGRESO, "200", null);
    Long gasto = crear(GASTO, "40", sobre);
    Estado original = consultarEstado();
    Estado concepto = editar(gasto, new MovimientoRequest("Concepto corregido", euros("40"), GASTO,
        fecha, sobre, List.of()), original);
    LocalDate fechaAnterior = fecha.minusDays(1);
    Estado fechaCorregida = editar(gasto, new MovimientoRequest("Concepto corregido", euros("40"), GASTO,
        fechaAnterior, sobre, List.of()), concepto);
    Estado ultimo = editar(gasto, new MovimientoRequest("Concepto definitivo", euros("40"), GASTO,
        fechaAnterior, sobre, List.of()), fechaCorregida);

    for (Estado revision : List.of(original, concepto, fechaCorregida, ultimo)) {
      comprobarSaldos(revision, "160", "160", Map.of(sobre, "0"));
      comprobarEfecto(revision, gasto, Map.of(sobre, "40"));
    }
    var cantidades = List.of(original, concepto, fechaCorregida, ultimo).stream()
        .map(estado -> estado.vinculadas(gasto).size()).toList();

    assertAll("Número de partidas vinculadas por revisión " + cantidades,
        () -> comprobarVolumen("primer cambio de concepto", original, concepto, gasto, "80"),
        () -> comprobarVolumen("cambio aislado de fecha", concepto, fechaCorregida, gasto, "80"),
        () -> comprobarVolumen("segundo cambio de concepto", fechaCorregida, ultimo, gasto, "80"));
  }

  @Test
  void a4ImputaSoloElEfectoVigenteTrasCambiarDestinoPeriodoYTipoVariasVeces() {
    darDeAltaPrevisionFutura();
    Long origen = crearSobre("Presupuesto de origen", "100");
    Long destino = crearSobre("Presupuesto de destino", "100");
    guardarFondosSinCompletarPresupuestos();
    asignar(origen, "30");
    Long gasto = crear(GASTO, "60", origen);
    Estado original = consultarEstado();
    comprobarEfecto(original, gasto, Map.of(origen, "30"));
    comprobarDestinado(origen, fecha, "60");
    comprobarDestinado(destino, fecha, "0");

    Estado traslado = editar(gasto, solicitud(GASTO, "70", destino), original);
    comprobarEfecto(traslado, gasto, Map.of(destino, "70"));
    comprobarDestinado(origen, fecha, "30");
    comprobarDestinado(destino, fecha, "70");

    LocalDate anterior = fecha.minusDays(1);
    Estado otroMes = editar(gasto, new MovimientoRequest("Movimiento corregido", euros("70"), GASTO,
        anterior, destino, List.of()), traslado);
    comprobarEfecto(otroMes, gasto, Map.of(destino, "70"));
    comprobarDestinado(origen, anterior, "0");
    comprobarDestinado(origen, fecha, "30");
    comprobarDestinado(destino, anterior, "70");
    comprobarDestinado(destino, fecha, "0");

    Estado ingreso = editar(gasto, new MovimientoRequest("Ingreso corregido", euros("50"), INGRESO,
        anterior, destino, List.of()), otroMes);
    comprobarEfecto(ingreso, gasto, Map.of());
    comprobarDestinado(destino, anterior, "50");
    comprobarDestinado(destino, fecha, "0");

    Estado vigente = editar(gasto, solicitud(GASTO, "40", destino), ingreso);
    comprobarEfecto(vigente, gasto, Map.of(destino, "40"));
    comprobarDestinado(origen, fecha, "30");
    comprobarDestinado(destino, anterior, "0");
    comprobarDestinado(destino, fecha, "40");

    asignaciones.procesarAsignacionesMensuales(usuario);
    Estado completado = consultarEstado();
    comprobarSaldos(completado, "280", "120", Map.of(origen, "100", destino, "60"));
    comprobarDestinado(origen, fecha, "100");
    comprobarDestinado(destino, fecha, "100");
    assertThat(completado.vinculadas(gasto)).isEqualTo(vigente.vinculadas(gasto));
    assertThat(completado.financieros()).isEqualTo(vigente.financieros());
    assertThat(completado.independientes()).containsAll(vigente.independientes());
    assertThat(completado.independientes()).filteredOn(p -> !vigente.independientes().contains(p))
        .satisfiesExactlyInAnyOrder(
            p -> comprobarAsignacionDelMes(p, origen, "70"),
            p -> comprobarAsignacionDelMes(p, destino, "60"));
    asignaciones.procesarAsignacionesMensuales(usuario);
    assertThat(consultarEstado()).isEqualTo(completado);
  }

  @Test
  void unAbonoRecurrenteSigueSinPoderEditarSuMovimiento() {
    Long configuracion = ingresos.crearIngreso(usuario, new IngresoRequest("Abono recurrente", euros("100"))).id();
    Long movimiento = jdbc.sql("SELECT id FROM movimientos WHERE usuario_id = :usuario AND ingreso_recurrente_id = :id")
        .param("usuario", usuario).param("id", configuracion).query(Long.class).single();
    Estado antes = consultarEstado();
    comprobarSaldos(antes, "100", "100", Map.of());

    Throwable error = catchThrowable(() ->
        movimientos.actualizarMovimiento(usuario, movimiento, solicitud(INGRESO, "60", null)));

    assertAll(
        () -> comprobarConflicto(error, "No se pueden editar directamente los movimientos generados por recurrencias."),
        () -> assertThat(consultarEstado()).isEqualTo(antes));
  }

  @Test
  void omitirLaCoberturaAlCambiarSoloElConceptoConservaExactamenteLaCoberturaMixta() throws Exception {
    Long donante = crearSobre("Donante de cobertura");
    Long destino = crearSobre("Destino cubierto");
    crear(INGRESO, "100", donante);
    crear(INGRESO, "20", null);
    Long gasto = crear(GASTO, "50", destino, cobertura(donante, "30"));
    Estado antes = consultarEstado();
    comprobarSaldos(antes, "70", "0", Map.of(donante, "70", destino, "0"));
    comprobarEfecto(antes, gasto, Map.of(donante, "-30", destino, "50"));

    var solicitud = new MovimientoRequest("Concepto nuevo", euros("50"), GASTO, fecha, destino, null);
    comprobarEdicionPorApi(gasto, solicitud);
    Estado despues = consultarEstado();

    comprobarEdicion(gasto, solicitud, antes, despues);
    comprobarSaldos(despues, "70", "0", Map.of(donante, "70", destino, "0"));
    assertThat(despues.partidas()).isEqualTo(antes.partidas());
  }

  @Test
  void coberturasNullYUnImporteDeDistintaEscalaConservanLaCoberturaPorHttp() throws Exception {
    Long donante = crearSobre("Donante");
    Long destino = crearSobre("Destino cubierto");
    crear(INGRESO, "100", donante);
    crear(INGRESO, "20", null);
    Long gasto = crear(GASTO, "50", destino, cobertura(donante, "30"));
    Estado antes = consultarEstado();
    assertThat(antes.financieros()).filteredOn(fila -> gasto.equals(fila.get("id"))).singleElement()
        .satisfies(fila -> assertThat(fila).containsEntry("importe", euros("50")));

    // El literal del JSON mantiene la escala 1 y la presencia explícita de coberturas.
    comprobarEdicionPorApi(gasto, """
        {"concepto":"Concepto con cobertura conservada","importe":50.0,"tipo":"GASTO",
         "fecha":"%s","sobreId":%d,"coberturas":null}
        """.formatted(fecha, destino));
    Estado despues = consultarEstado();
    var solicitud = new MovimientoRequest(
        "Concepto con cobertura conservada", new BigDecimal("50.0"), GASTO, fecha, destino, null);

    comprobarEdicion(gasto, solicitud, antes, despues);
    assertThat(despues.partidas()).isEqualTo(antes.partidas());
    comprobarEfecto(despues, gasto, Map.of(donante, "-30", destino, "50"));
    comprobarSaldos(despues, "70", "0", Map.of(donante, "70", destino, "0"));
  }

  @Test
  void cambiarSoloLaFechaTrasladaElEfectoMensualSinEscribirPartidas() throws Exception {
    darDeAltaPrevisionFutura();
    Long destino = crearSobre("Presupuesto de la cobertura", "100");
    guardarFondosSinCompletarPresupuestos();
    Long gasto = crear(GASTO, "40", destino);
    Estado antes = consultarEstado();
    comprobarDestinado(destino, fecha, "40");
    LocalDate anterior = fecha.minusDays(1);
    comprobarDestinado(destino, anterior, "0");

    var solicitud = new MovimientoRequest("Movimiento original", euros("40"), GASTO, anterior, destino, null);
    comprobarEdicionPorApi(gasto, solicitud);
    Estado despues = consultarEstado();
    comprobarEdicion(gasto, solicitud, antes, despues);
    assertThat(despues.partidas()).isEqualTo(antes.partidas());
    comprobarSaldos(despues, "280", "280", Map.of(destino, "0"));
    comprobarDestinado(destino, anterior, "40");
    comprobarDestinado(destino, fecha, "0");

    asignaciones.procesarAsignacionesMensuales(usuario);
    Estado completado = consultarEstado();
    comprobarDestinado(destino, fecha, "100");
    comprobarSaldos(completado, "280", "180", Map.of(destino, "100"));
    assertThat(completado.independientes()).singleElement()
        .satisfies(partida -> comprobarAsignacionDelMes(partida, destino, "100"));
    assertThat(completado.vinculadas(gasto)).isEqualTo(antes.vinculadas(gasto));
  }

  @Test
  void laCoberturaExplicitaCambiaElDonanteSinCambiarImporteTipoNiSobre() throws Exception {
    Long original = crearSobre("Donante original");
    Long nuevo = crearSobre("Donante solicitado");
    Long destino = crearSobre("Destino");
    crear(INGRESO, "100", original);
    crear(INGRESO, "100", nuevo);
    crear(INGRESO, "20", null);
    Long gasto = crear(GASTO, "60", destino, cobertura(original, "40"));
    Estado antes = consultarEstado();
    comprobarEfecto(antes, gasto, Map.of(original, "-40", destino, "60"));

    var solicitud = solicitud(GASTO, "60", destino, cobertura(nuevo, "40"));
    comprobarEdicionPorApi(gasto, solicitud);
    Estado despues = consultarEstado();
    comprobarEdicion(gasto, solicitud, antes, despues);
    comprobarSaldos(despues, "160", "0", Map.of(original, "100", nuevo, "60", destino, "0"));
    comprobarEfecto(despues, gasto, Map.of(nuevo, "-40", destino, "60"));
  }

  @Test
  void unaListaDeCoberturasVaciaSolicitaRecalcularSinDonantes() throws Exception {
    Long donante = crearSobre("Donante inicial");
    Long destino = crearSobre("Destino");
    crear(INGRESO, "100", donante);
    crear(INGRESO, "20", null);
    Long gasto = crear(GASTO, "50", destino, cobertura(donante, "30"));
    crear(INGRESO, "30", null);
    Estado antes = consultarEstado();
    comprobarEfecto(antes, gasto, Map.of(donante, "-30", destino, "50"));

    var solicitud = solicitud(GASTO, "50", destino);
    comprobarEdicionPorApi(gasto, solicitud);
    Estado despues = consultarEstado();
    comprobarEdicion(gasto, solicitud, antes, despues);
    comprobarSaldos(despues, "100", "0", Map.of(donante, "100", destino, "0"));
    comprobarEfecto(despues, gasto, Map.of(destino, "50"));
  }

  @Test
  void laBajaDeUnDonanteYaRestituidoNoImpideOtraEdicionFinanciera() {
    Long archivado = crearSobre("Donante histórico");
    Long vigente = crearSobre("Donante vigente");
    Long destino = crearSobre("Destino");
    crear(INGRESO, "70", archivado);
    crear(INGRESO, "100", vigente);
    crear(INGRESO, "20", null);
    Long gasto = crear(GASTO, "50", destino, cobertura(archivado, "30"));
    editar(gasto, solicitud(GASTO, "40", destino, cobertura(vigente, "20")), consultarEstado());
    sobres.desactivarSobre(usuario, archivado);
    Estado antes = consultarEstado();
    comprobarEfecto(antes, gasto, Map.of(vigente, "-20", destino, "40"));
    comprobarSaldos(antes, "150", "70", Map.of(archivado, "0", vigente, "80", destino, "0"));

    Estado despues = editar(gasto, solicitud(GASTO, "10", null), antes);
    comprobarSaldos(despues, "180", "80", Map.of(archivado, "0", vigente, "100", destino, "0"));
    comprobarEfecto(despues, gasto, Map.of());
    assertThat(nuevasVinculadas(antes, despues, gasto)).noneMatch(p -> p.sobreId().equals(archivado));
  }

  @Test
  void unDonanteDesactivadoConEfectoVigenteImpideLaEdicionYConservaElEstado() {
    Long archivado = crearSobre("Donante con retirada vigente");
    crear(INGRESO, "100", archivado);
    Long gasto = crear(GASTO, "40", null, cobertura(archivado, "40"));
    sobres.desactivarSobre(usuario, archivado);
    Estado antes = consultarEstado();
    comprobarSaldos(antes, "60", "60", Map.of(archivado, "0"));
    comprobarEfecto(antes, gasto, Map.of(archivado, "-40"));

    var financiera = solicitud(GASTO, "30", null);
    var metadatos = new MovimientoRequest("Solo concepto", euros("40"), GASTO, fecha, null, null);
    for (var solicitud : List.of(financiera, metadatos)) {
      Throwable error = catchThrowable(() -> movimientos.actualizarMovimiento(usuario, gasto, solicitud));
      assertAll(
          () -> comprobarConflicto(error,
              "No se puede editar el movimiento porque una compensación presupuestaria afecta a un sobre desactivado."),
          () -> assertThat(consultarEstado()).isEqualTo(antes));
    }
  }

  @Test
  void editarSoloLosMetadatosDelMovimientoDeUnSobreAhoraDesactivadoSigueProhibido() {
    Long archivado = crearSobre("Sobre archivado");
    Long ingreso = crear(INGRESO, "100", archivado);
    sobres.desactivarSobre(usuario, archivado);
    Estado antes = consultarEstado();
    var solicitud = new MovimientoRequest("Solo concepto", euros("100"), INGRESO, fecha, archivado, null);

    Throwable error = catchThrowable(() -> movimientos.actualizarMovimiento(usuario, ingreso, solicitud));

    assertAll(
        () -> comprobarConflicto(error, "No se puede editar un movimiento asociado a un sobre desactivado."),
        () -> assertThat(consultarEstado()).isEqualTo(antes));
  }

  @Test
  void variasCoberturasMixtasConCentimosYTransferenciasIndependientesSoloCompensanElEfectoVigente(
      TestReporter informe) {
    Long donanteA = crearSobre("Donante A");
    Long donanteB = crearSobre("Donante B");
    Long destinoX = crearSobre("Destino X");
    Long destinoY = crearSobre("Destino Y");
    Long reserva = crearSobre("Reserva");
    crear(INGRESO, "100", donanteA);
    crear(INGRESO, "100", donanteB);
    crear(INGRESO, "20.01", null);
    Long gasto = crear(GASTO, "50.03", destinoX, cobertura(donanteA, "30.02"));
    Estado original = consultarEstado();
    comprobarEfecto(original, gasto, Map.of(donanteA, "-30.02", destinoX, "50.03"));

    transferir(donanteA, donanteB, "10");
    Estado primera = editar(gasto, solicitud(GASTO, "40.02", destinoY, cobertura(donanteB, "20.01")), consultarEstado());
    comprobarSaldos(primera, "179.99", "0",
        Map.of(donanteA, "90", donanteB, "89.99", destinoX, "0", destinoY, "0", reserva, "0"));
    comprobarEfecto(primera, gasto, Map.of(donanteB, "-20.01", destinoY, "40.02"));

    transferir(donanteB, reserva, "20");
    Estado segunda = editar(gasto, solicitud(GASTO, "30.02", destinoX, cobertura(donanteA, "10.01")), consultarEstado());
    comprobarSaldos(segunda, "189.99", "0",
        Map.of(donanteA, "79.99", donanteB, "90", destinoX, "0", destinoY, "0", reserva, "20"));
    comprobarEfecto(segunda, gasto, Map.of(donanteA, "-10.01", destinoX, "30.02"));

    transferir(reserva, donanteA, "5");
    Estado tercera = editar(gasto, solicitud(GASTO, "25.02", destinoY, cobertura(donanteB, "5.01")), consultarEstado());
    comprobarSaldos(tercera, "194.99", "0",
        Map.of(donanteA, "95", donanteB, "84.99", destinoX, "0", destinoY, "0", reserva, "15"));
    comprobarEfecto(tercera, gasto, Map.of(donanteB, "-5.01", destinoY, "25.02"));
    informe.publishEntry("Partidas vinculadas", List.of(original, primera, segunda, tercera).stream()
        .map(estado -> estado.vinculadas(gasto).size()).toList().toString());
    assertAll(
        () -> comprobarVolumen("primera cobertura mixta", original, primera, gasto, "140.08"),
        () -> comprobarVolumen("segunda cobertura mixta", primera, segunda, gasto, "100.06"),
        () -> comprobarVolumen("tercera cobertura mixta", segunda, tercera, gasto, "70.06"));
  }

  void rechazaUnaPartidaVinculadaDeOtroTitularSinModificarNingunaFila() {
    Long destino = crearSobre("Destino propio");
    crear(INGRESO, "100", null);
    Long gasto = crear(GASTO, "40", destino);
    Long otro = usuarios.registrarUsuario(new RegistroUsuarioRequest("Otro titular",
        UUID.randomUUID() + "@example.test", "contrasena-sintetica")).id();
    assertThat(jdbc.sql("""
        UPDATE movimientos_presupuesto SET usuario_id = :otro WHERE movimiento_id = :gasto
        """).param("otro", otro).param("gasto", gasto).update()).isOne();
    var saldosAntes = consultarEstado();
    var vinculadas = jdbc.sql("SELECT * FROM movimientos_presupuesto WHERE movimiento_id = :gasto ORDER BY id")
        .param("gasto", gasto);
    var antes = vinculadas.query().listOfRows();

    Throwable error = catchThrowable(() -> movimientos.actualizarMovimiento(usuario, gasto, solicitud(GASTO, "10", null)));

    assertAll(
        () -> assertThat(error).isInstanceOfSatisfying(ResponseStatusException.class,
            excepcion -> assertThat(excepcion.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND)),
        () -> assertThat(consultarEstado()).isEqualTo(saldosAntes),
        () -> assertThat(vinculadas.query().listOfRows()).isEqualTo(antes));
  }

  private void comprobarEdicionPorApi(Long id, MovimientoRequest solicitud) throws Exception {
    Map<String, Object> cuerpo = new LinkedHashMap<>();
    cuerpo.put("concepto", solicitud.concepto());
    cuerpo.put("importe", solicitud.importe());
    cuerpo.put("tipo", solicitud.tipo());
    cuerpo.put("fecha", solicitud.fecha());
    cuerpo.put("sobreId", solicitud.sobreId());
    if (solicitud.coberturas() != null) {
      cuerpo.put("coberturas", solicitud.coberturas());
    }
    comprobarEdicionPorApi(id, json.writeValueAsString(cuerpo));
  }

  private void comprobarEdicionPorApi(Long id, String cuerpo) throws Exception {
    var respuesta = mvc.perform(put("/api/movimientos/{id}", id)
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
        .contentType(MediaType.APPLICATION_JSON)
        .content(cuerpo)).andReturn().getResponse();
    assertThat(respuesta.getStatus()).as(respuesta.getContentAsString()).isEqualTo(HttpStatus.OK.value());
  }

  private Long crearSobre(String nombre) {
    return crearSobre(nombre, "0");
  }

  private Long crearSobre(String nombre, String mensual) {
    return sobres.crearSobre(usuario,
        new CrearSobreRequest(nombre, null, null, null, euros("0"), euros(mensual), 1)).id();
  }

  private Long crear(TipoMovimiento tipo, String importe, Long sobre, CoberturaMovimientoRequest... coberturas) {
    return movimientos.crearMovimiento(usuario,
        new MovimientoRequest("Movimiento original", euros(importe), tipo, fecha, sobre, List.of(coberturas))).id();
  }

  private MovimientoRequest solicitud(TipoMovimiento tipo, String importe, Long sobre,
      CoberturaMovimientoRequest... coberturas) {
    return new MovimientoRequest("Movimiento corregido", euros(importe), tipo, fecha, sobre, List.of(coberturas));
  }

  private static CoberturaMovimientoRequest cobertura(Long sobre, String importe) {
    return new CoberturaMovimientoRequest(sobre, euros(importe));
  }

  private void asignar(Long sobre, String importe) {
    presupuesto.asignar(usuario, new AsignarPresupuestoRequest(sobre, euros(importe), "Asignación independiente"));
  }

  private void transferir(Long origen, Long destino, String importe) {
    presupuesto.transferir(usuario,
        new TransferirPresupuestoRequest(origen, destino, euros(importe), "Transferencia independiente"));
  }

  private Estado editar(Long id, MovimientoRequest solicitud, Estado antes) {
    movimientos.actualizarMovimiento(usuario, id, solicitud);
    Estado despues = consultarEstado();
    comprobarEdicion(id, solicitud, antes, despues);
    return despues;
  }

  private void comprobarEdicion(Long id, MovimientoRequest solicitud, Estado antes, Estado despues) {
    var guardado = movimientos.obtenerMovimiento(usuario, id);
    assertAll(
        () -> assertThat(guardado.id()).isEqualTo(id),
        () -> assertThat(guardado.tipo()).isEqualTo(solicitud.tipo()),
        () -> assertThat(guardado.concepto()).isEqualTo(solicitud.concepto()),
        () -> assertThat(guardado.importe()).isEqualByComparingTo(solicitud.importe()),
        () -> assertThat(guardado.sobreId()).isEqualTo(solicitud.sobreId()),
        () -> assertThat(guardado.fecha()).isEqualTo(solicitud.fecha()),
        () -> assertThat(despues.financieros()).as("mismas identidades, sin apuntes temporales")
            .extracting(fila -> fila.get("id"))
            .containsExactlyElementsOf(antes.financieros().stream().map(fila -> fila.get("id")).toList()),
        () -> assertThat(despues.financieros()).filteredOn(fila -> !fila.get("id").equals(id))
            .containsExactlyElementsOf(antes.financieros().stream().filter(fila -> !fila.get("id").equals(id)).toList()),
        () -> assertThat(despues.partidas()).as("historial anterior conservado").containsAll(antes.partidas()),
        () -> assertThat(despues.independientes()).as("partidas independientes intactas")
            .isEqualTo(antes.independientes()));
  }

  private void darDeAltaPrevisionFutura() {
    // Permite presupuestos mensuales sin generar un abono para la preparación del caso.
    assertThat(jdbc.sql("""
        INSERT INTO ingresos_recurrentes (usuario_id, nombre, importe, dia_mes, activo, fecha_creacion, fecha_alta_negocio)
        VALUES (:usuario, 'Previsión futura de prueba', 1000, 1, true, CAST(:inicio AS timestamp) AT TIME ZONE 'Europe/Madrid', CAST(:inicio AS date))
        """).param("usuario", usuario).param("inicio", fecha.plusMonths(1).atStartOfDay()).update()).isOne();
  }

  private void guardarFondosSinCompletarPresupuestos() {
    assertThat(jdbc.sql("""
        INSERT INTO movimientos (usuario_id, tipo, concepto, importe, fecha)
        VALUES (:usuario, 'INGRESO', 'Fondos previos para comprobar A4', 320, :fecha)
        """).param("usuario", usuario).param("fecha", fecha.minusDays(1)).update()).isOne();
  }

  private void comprobarDestinado(Long sobre, LocalDate dia, String esperado) {
    LocalDate inicio = dia.withDayOfMonth(1);
    assertThat(partidas.calcularImporteDestinadoAlSobre(usuario, sobre, inicio, inicio.plusMonths(1)))
        .as("importe destinado al sobre %s en %s", sobre, YearMonth.from(dia)).isEqualByComparingTo(esperado);
  }

  private void comprobarAsignacionDelMes(Partida partida, Long sobre, String importe) {
    assertThat(partida.sobreId()).isEqualTo(sobre);
    assertThat(partida.tipo()).isEqualTo("ASIGNACION");
    assertThat(YearMonth.from(partida.fecha())).isEqualTo(YearMonth.from(fecha));
    assertThat(partida.importe()).isEqualTo(euros(importe));
  }

  private Estado consultarEstado() {
    var saldos = presupuesto.consultarSaldos(usuario);
    Map<Long, BigDecimal> saldosMonetarios = new LinkedHashMap<>();
    saldos.saldosSobres().forEach((sobre, saldo) -> saldosMonetarios.put(sobre, saldo.setScale(2)));
    return new Estado(movimientos.consultarSaldoTotal(usuario), saldos.sinAsignar(), saldosMonetarios,
        consultarFilasFinancieras(), consultarFilasPresupuestarias());
  }

  private List<Map<String, Object>> consultarFilasFinancieras() {
    return jdbc.sql("SELECT * FROM movimientos WHERE usuario_id = :usuario ORDER BY id")
        .param("usuario", usuario).query().listOfRows();
  }

  private List<Partida> consultarFilasPresupuestarias() {
    return jdbc.sql("""
        SELECT id, operacion_id, sobre_id, movimiento_id, tipo, concepto, importe, fecha
        FROM movimientos_presupuesto WHERE usuario_id = :usuario ORDER BY id
        """).param("usuario", usuario).query(Partida.class).list();
  }

  private static void comprobarSaldos(Estado estado, String total, String sinAsignar, Map<Long, String> sobres) {
    assertAll(
        () -> assertThat(estado.total()).as("saldo total").isEqualByComparingTo(total),
        () -> assertThat(estado.sinAsignar()).as("dinero sin asignar").isEqualByComparingTo(sinAsignar),
        () -> assertThat(estado.sobres()).as("saldos de los sobres").isEqualTo(importes(sobres)));
  }

  private static void comprobarEfecto(Estado estado, Long movimiento, Map<Long, String> esperado) {
    Map<Long, BigDecimal> neto = new LinkedHashMap<>();
    for (Partida partida : estado.vinculadas(movimiento)) {
      neto.merge(partida.sobreId(), partida.importe(), BigDecimal::add);
    }
    neto.values().removeIf(importe -> importe.signum() == 0);
    assertThat(neto).as("efecto neto vinculado por sobre").isEqualTo(importes(esperado));
  }

  private static Map<Long, BigDecimal> importes(Map<Long, String> valores) {
    Map<Long, BigDecimal> importes = new LinkedHashMap<>();
    valores.forEach((sobre, importe) -> importes.put(sobre, euros(importe)));
    return importes;
  }

  private static List<Partida> nuevasVinculadas(Estado antes, Estado despues, Long movimiento) {
    var previas = antes.vinculadas(movimiento);
    return despues.vinculadas(movimiento).stream().filter(partida -> !previas.contains(partida)).toList();
  }

  private static void comprobarVolumen(String paso, Estado antes, Estado despues, Long movimiento, String maximo) {
    // Permite reutilizar la cobertura vigente o compensarla y aplicarla de nuevo.
    BigDecimal volumen = nuevasVinculadas(antes, despues, movimiento).stream()
        .map(partida -> partida.importe().abs()).reduce(BigDecimal.ZERO, BigDecimal::add);
    assertThat(volumen).as("%s, volumen de partidas nuevas y sin contar un número fijo de filas", paso)
        .isLessThanOrEqualTo(euros(maximo));
  }

  private static void comprobarConflicto(Throwable error, String motivo) {
    assertThat(error).isInstanceOfSatisfying(ResponseStatusException.class, conflicto -> {
      assertThat(conflicto.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
      assertThat(conflicto.getReason()).isEqualTo(motivo);
    });
  }

  private static BigDecimal euros(String importe) {
    return new BigDecimal(importe).setScale(2);
  }

  private record Partida(Long id, Long operacionId, Long sobreId, Long movimientoId, String tipo,
      String concepto, BigDecimal importe, LocalDate fecha) {}

  private record Estado(BigDecimal total, BigDecimal sinAsignar, Map<Long, BigDecimal> sobres,
      List<Map<String, Object>> financieros, List<Partida> partidas) {

    List<Partida> vinculadas(Long movimiento) {
      return partidas.stream().filter(partida -> Objects.equals(partida.movimientoId(), movimiento)).toList();
    }

    List<Partida> independientes() {
      return partidas.stream().filter(partida -> partida.movimientoId() == null).toList();
    }
  }
}

@SpringBootTest(properties = "spring.flyway.target=17")
@IsolatedPostgres
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class CompensacionesEdicionV17Tests {

  @Autowired private ApplicationContext contexto;
  private CompensacionesEdicionTests escenario;

  @BeforeEach
  void prepararEscenarioHistorico() {
    escenario = new CompensacionesEdicionTests();
    contexto.getAutowireCapableBeanFactory().autowireBean(escenario);
    escenario.prepararUsuarioSintetico();
  }

  @Test
  void rechazaUnaPartidaVinculadaDeOtroTitularSinModificarNingunaFila() {
    escenario.rechazaUnaPartidaVinculadaDeOtroTitularSinModificarNingunaFila();
  }
}
