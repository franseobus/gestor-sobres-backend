package com.example.demo.presupuesto;

import static com.example.demo.movimiento.TipoMovimiento.GASTO;
import static com.example.demo.movimiento.TipoMovimiento.INGRESO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;

import com.example.demo.CicloRecurrenteUsuario;
import com.example.demo.EjecucionRecurrentesOrquestador;
import com.example.demo.gasto.GastoService;
import com.example.demo.gasto.dto.GastoRequest;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionService;
import com.example.demo.ingreso.IngresoService;
import com.example.demo.ingreso.dto.IngresoRequest;
import com.example.demo.movimiento.MovimientoService;
import com.example.demo.movimiento.TipoMovimiento;
import com.example.demo.movimiento.dto.CoberturaMovimientoRequest;
import com.example.demo.movimiento.dto.MovimientoRequest;
import com.example.demo.presupuesto.dto.AsignarPresupuestoRequest;
import com.example.demo.presupuesto.dto.RetirarPresupuestoRequest;
import com.example.demo.presupuesto.dto.TransferirPresupuestoRequest;
import com.example.demo.sobre.SobreService;
import com.example.demo.sobre.dto.ActualizarSobreRequest;
import com.example.demo.sobre.dto.CrearSobreRequest;
import com.example.demo.support.IsolatedPostgres;
import com.example.demo.support.RelojPruebas;
import com.example.demo.usuario.UsuarioRepository;
import com.example.demo.usuario.UsuarioService;
import com.example.demo.usuario.dto.RegistroUsuarioRequest;

@SpringBootTest
@IsolatedPostgres
class AsignacionMensualTests {

  @Autowired private UsuarioService usuarios;
  @Autowired private UsuarioRepository usuarioRepository;
  @Autowired private SobreService sobres;
  @Autowired private MovimientoService movimientos;
  @Autowired private MovimientoPresupuestoService presupuesto;
  @Autowired private AsignacionMensualService asignaciones;
  @Autowired private IngresoService ingresos;
  @Autowired private GastoService gastos;
  @Autowired private IngresoRecurrenteEjecucionService ejecucionesIngreso;
  @Autowired private CicloRecurrenteUsuario cicloUsuario;
  @Autowired private JdbcClient jdbc;

  private Long usuarioId;
  private YearMonth periodo;
  private LocalDate fechaMes;
  private LocalDate fechaAnterior;

  @BeforeEach
  void prepararUsuarioSintetico() {
    periodo = YearMonth.now(RelojPruebas.MADRID);
    fechaMes = periodo.atDay(1);
    fechaAnterior = periodo.minusMonths(1).atEndOfMonth();
    usuarioId = usuarios.registrarUsuario(new RegistroUsuarioRequest("Prueba de asignación mensual",
        "asignacion-mensual-" + UUID.randomUUID() + "@example.test", "contrasena-sintetica")).id();
    // Permite fijar presupuestos sin abonar dinero ni crear una obligación vencida.
    guardarPrevision("Previsión del mes siguiente", "1000", periodo.plusMonths(1).atDay(1));
  }

  @Test
  void losNuevosIngresosCompletanPorPrioridadYLasReejecucionesSonIdempotentes() {
    Long baja = crearSobre("Prioridad media", "50", "0", 2);
    Long alta = crearSobre("Prioridad alta", "70", "0", 1);
    Long archivado = crearSobre("Archivado", "80", "0", 1);
    sobres.desactivarSobre(usuarioId, archivado);

    ingresar("Ingreso parcial", "50", null, fechaMes);
    comprobarEstado("0", Map.of(alta, "50", baja, "0", archivado, "0"), mensual(alta, "50"));

    ingresar("Segundo ingreso", "50", null, fechaMes);
    comprobarEstado("0", Map.of(alta, "70", baja, "30", archivado, "0"),
        mensual(alta, "50"), mensual(alta, "20"), mensual(baja, "30"));

    ingresar("Tercer ingreso", "30", null, fechaMes);
    asignaciones.procesarAsignacionesMensuales(usuarioId);
    asignaciones.procesarAsignacionesMensuales(usuarioId);
    comprobarEstado("10", Map.of(alta, "70", baja, "50", archivado, "0"),
        mensual(alta, "50"), mensual(alta, "20"), mensual(baja, "30"), mensual(baja, "20"));
  }

  @Test
  void alCambiarDePeriodoCaducaLoPendienteYSeConservaLoYaAsignado() {
    Long sobre = crearSobre("Sobre con saldo anterior");
    String conceptoAnterior = "Asignación mensual " + periodo.minusMonths(1);
    guardarIngresoSinDispararAsignaciones("30", fechaAnterior);
    asignar(sobre, "30", conceptoAnterior);
    assertThat(jdbc.sql("""
        UPDATE movimientos_presupuesto SET fecha = :fecha WHERE usuario_id = :usuario AND sobre_id = :sobre
        """).param("fecha", fechaAnterior).param("usuario", usuarioId).param("sobre", sobre).update()).isOne();
    assertThat(jdbc.sql("""
        UPDATE sobres SET periodo_asignacion = :periodo, importe_asignado_periodo = 30
        WHERE id = :sobre AND usuario_id = :usuario
        """).param("periodo", periodo.minusMonths(1).toString()).param("sobre", sobre)
        .param("usuario", usuarioId).update()).isOne();
    var anterior = apunte(sobre, "ASIGNACION", conceptoAnterior, "30", null);
    comprobarEstado("0", Map.of(sobre, "30"), anterior);

    ingresar("Fondos del mes actual", "150", null, fechaMes);

    comprobarEstado("50", Map.of(sobre, "130"), anterior, mensual(sobre, "100"));
  }

  @Test
  @DirtiesContext(methodMode = DirtiesContext.MethodMode.BEFORE_METHOD)
  void laRecuperacionDeArranqueEjecutaElIngresoLuegoAsignaYFinalmenteRegistraElGasto() {
    Long sobre = crearSobre("Sobre de arranque", "60", "0", 1);
    guardarPrevision("Ingreso a recuperar", "100", fechaMes);
    Long gasto = gastos.crearGasto(usuarioId, new GastoRequest(
        "Gasto a recuperar", euros("20"), (short) 1, sobre)).id();
    assertThat(jdbc.sql("""
        UPDATE gastos_recurrentes SET fecha_creacion = CAST(:creacion AS timestamp) AT TIME ZONE 'Europe/Madrid', fecha_alta_negocio = CAST(:creacion AS date) WHERE id = :gasto AND usuario_id = :usuario
        """).param("creacion", fechaMes.atStartOfDay()).param("gasto", gasto)
        .param("usuario", usuarioId).update()).isOne();
    comprobarEstado("0", Map.of(sobre, "0"));

    var recuperacion = new EjecucionRecurrentesOrquestador(cicloUsuario, usuarioRepository);
    recuperacion.recuperarObligacionesAlArrancar();
    recuperacion.recuperarObligacionesAlArrancar();

    comprobarEstado("40", Map.of(sobre, "40"), mensual(sobre, "60"));
    assertThat(jdbc.sql("SELECT concepto FROM movimientos WHERE usuario_id = :usuario ORDER BY id")
        .param("usuario", usuarioId).query(String.class).list())
        .containsExactly("Ingreso a recuperar", "Gasto a recuperar");
  }

  @ParameterizedTest
  @CsvSource({"110,30,0", "150,50,20"})
  void aumentarUnPresupuestoAsignaEnElMomentoRespetandoLaPrioridad(
      String fondos, String asignadoAlSegundo, String sinAsignar) {
    Long segundo = crearSobre("Sobre que cambia", "20", "0", 2);
    Long primero = crearSobre("Sobre prioritario", "80", "0", 1);
    guardarIngresoSinDispararAsignaciones(fondos, fechaMes);

    cambiarPresupuesto(segundo, "50");

    comprobarEstado(sinAsignar, Map.of(primero, "80", segundo, asignadoAlSegundo),
        mensual(primero, "80"), mensual(segundo, asignadoAlSegundo));
  }

  @Test
  void reducirElPresupuestoConservaElSaldoRealSinRetiradas() {
    Long sobre = crearSobre("Sobre que cambia");
    ingresar("Fondos suficientes", "100", null, fechaMes);

    cambiarPresupuesto(sobre, "60");

    comprobarEstado("0", Map.of(sobre, "100"), mensual(sobre, "100"));
  }

  @ParameterizedTest
  @CsvSource({"0,100", "40,60"})
  void crearUnSobreCompletaDeInmediatoElPresupuestoContandoLaAsignacionInicial(
      String inicial, String automatico) {
    ingresar("Fondos ya disponibles", "150", null, fechaMes);

    Long nuevo = crearSobre("Sobre nuevo", "100", inicial, 2);

    if (inicial.equals("0")) {
      comprobarEstado("50", Map.of(nuevo, "100"), mensual(nuevo, automatico));
    } else {
      comprobarEstado("50", Map.of(nuevo, "100"),
          apunte(nuevo, "ASIGNACION", "Asignación inicial: Sobre nuevo", inicial, null), mensual(nuevo, automatico));
    }
  }

  @Test
  void unaAsignacionManualCuentaParaElImportePendienteDelMes() {
    Long sobre = crearSobre("Sobre");
    guardarIngresoSinDispararAsignaciones("150", fechaMes);
    asignar(sobre, "40", "Asignación manual");

    asignaciones.procesarAsignacionesMensuales(usuarioId);

    comprobarEstado("50", Map.of(sobre, "100"),
        apunte(sobre, "ASIGNACION", "Asignación manual", "40", null), mensual(sobre, "60"));
  }

  @Test
  void permiteSuperarElPresupuestoManualmenteSinAgregarUnaAsignacionAutomatica() {
    Long sobre = crearSobre("Sobre");
    guardarIngresoSinDispararAsignaciones("150", fechaMes);
    asignar(sobre, "120", "Asignación voluntaria");
    var manual = apunte(sobre, "ASIGNACION", "Asignación voluntaria", "120", null);
    comprobarEstado("30", Map.of(sobre, "120"), manual);

    asignaciones.procesarAsignacionesMensuales(usuarioId);

    comprobarEstado("30", Map.of(sobre, "120"), manual);
  }

  @Test
  void unaTransferenciaEntranteCuentaParaElImportePendienteDelMes() {
    Long origen = crearSobre("Origen", "0", "0", 2);
    Long destino = crearSobre("Destino");
    ingresar("Fondos del origen", "60", origen, fechaMes);
    transferir(origen, destino, "40", "Transferencia manual");

    ingresar("Fondos sin asignar", "150", null, fechaMes);

    comprobarEstado("90", Map.of(origen, "20", destino, "100"),
        apunte(origen, "TRANSFERENCIA", "Transferencia manual", "-40", null),
        apunte(destino, "TRANSFERENCIA", "Transferencia manual", "40", null), mensual(destino, "60"));
  }

  @ParameterizedTest
  @CsvSource({"true,60,100,90", "false,100,140,50"})
  void unIngresoDirectoCuentaSoloSiSuFechaEfectivaPerteneceAlMes(
      boolean delMes, String automatico, String saldo, String sinAsignar) {
    Long sobre = crearSobre("Sobre");
    LocalDate efectiva = delMes ? fechaMes : fechaAnterior;
    Long ingreso = ingresar("Ingreso directo", "40", sobre, efectiva);

    ingresar("Fondos sin asignar", "150", null, fechaMes);

    comprobarMovimiento(ingreso, INGRESO, sobre, "40", efectiva);
    comprobarEstado(sinAsignar, Map.of(sobre, saldo), mensual(sobre, automatico));
  }

  @ParameterizedTest
  @CsvSource({"true,60,50", "false,100,10"})
  void laCoberturaDesdeDineroSinAsignarCuentaSegunLaFechaEfectivaDelGasto(
      boolean delMes, String automatico, String sinAsignar) {
    Long sobre = crearSobre("Sobre");
    guardarIngresoSinDispararAsignaciones("150", fechaMes);
    LocalDate efectiva = delMes ? fechaMes : fechaAnterior;
    Long gasto = gastar("Gasto con cobertura automática", "40", sobre, efectiva);
    var cobertura = apunte(sobre, "ASIGNACION", "Cobertura automática de gasto", "40", gasto);
    comprobarEstado("110", Map.of(sobre, "0"), cobertura);

    asignaciones.procesarAsignacionesMensuales(usuarioId);

    comprobarMovimiento(gasto, GASTO, sobre, "40", efectiva);
    comprobarEstado(sinAsignar, Map.of(sobre, automatico), cobertura, mensual(sobre, automatico));
  }

  @Test
  void unaCoberturaDesdeOtroSobreCuentaAunqueElGastoConsumaEseDinero() {
    Long origen = crearSobre("Origen", "0", "0", 2);
    Long destino = crearSobre("Destino");
    ingresar("Fondos del origen", "100", origen, fechaMes);
    Long gasto = gastar("Gasto con cobertura externa", "40", destino, fechaMes,
        new CoberturaMovimientoRequest(origen, euros("40")));

    ingresar("Fondos sin asignar", "100", null, fechaMes);

    comprobarMovimiento(gasto, GASTO, destino, "40", fechaMes);
    comprobarEstado("40", Map.of(origen, "60", destino, "60"),
        apunte(origen, "TRANSFERENCIA", "Cobertura de gasto", "-40", gasto),
        apunte(destino, "TRANSFERENCIA", "Cobertura de gasto", "40", gasto), mensual(destino, "60"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"gasto", "retirada", "transferencia"})
  void lasSalidasNoReponenElImporteYaDestinadoAlPresupuesto(String tipo) {
    Long sobre = crearSobre("Sobre");
    Long destino = crearSobre("Otro sobre", "0", "0", 2);
    ingresar("Fondos del mes", "100", null, fechaMes);

    switch (tipo) {
      case "gasto" -> {
        Long gasto = gastar("Salida", "30", sobre, fechaMes);
        ingresar("Fondos adicionales", "30", null, fechaMes);
        comprobarMovimiento(gasto, GASTO, sobre, "30", fechaMes);
        comprobarEstado("30", Map.of(sobre, "70", destino, "0"), mensual(sobre, "100"));
      }
      case "retirada" -> {
        presupuesto.retirar(usuarioId, new RetirarPresupuestoRequest(sobre, euros("30"), "Salida"));
        ingresar("Fondos adicionales", "30", null, fechaMes);
        comprobarEstado("60", Map.of(sobre, "70", destino, "0"), mensual(sobre, "100"),
            apunte(sobre, "RETIRADA", "Salida", "-30", null));
      }
      case "transferencia" -> {
        transferir(sobre, destino, "30", "Salida");
        ingresar("Fondos adicionales", "30", null, fechaMes);
        comprobarEstado("30", Map.of(sobre, "70", destino, "30"), mensual(sobre, "100"),
            apunte(sobre, "TRANSFERENCIA", "Salida", "-30", null),
            apunte(destino, "TRANSFERENCIA", "Salida", "30", null));
      }
      default -> throw new AssertionError("Operación de prueba desconocida: " + tipo);
    }
  }

  @Test
  void trasEditarUnIngresoDirectoSeComputaSoloSuImporteCorregido() {
    Long sobre = crearSobre("Sobre");
    Long ingreso = ingresar("Ingreso original", "30", sobre, fechaMes);
    editar(ingreso, INGRESO, "50", sobre, fechaMes);

    ingresar("Fondos sin asignar", "100", null, fechaMes);

    comprobarMovimiento(ingreso, INGRESO, sobre, "50", fechaMes);
    comprobarEstado("50", Map.of(sobre, "100"), mensual(sobre, "50"));
  }

  @ParameterizedTest
  @CsvSource({"true,60,100,40", "false,100,140,0"})
  void cambiarLaFechaDeUnIngresoLoComputaSoloEnSuPeriodoCorregido(
      boolean haciaElMesActual, String automatico, String saldo, String sinAsignar) {
    Long sobre = crearSobre("Sobre");
    LocalDate original = haciaElMesActual ? fechaAnterior : fechaMes;
    LocalDate corregida = haciaElMesActual ? fechaMes : fechaAnterior;
    Long ingreso = ingresar("Ingreso con fecha original", "40", sobre, original);
    editar(ingreso, INGRESO, "40", sobre, corregida);
    comprobarEstado("0", Map.of(sobre, "40"));

    ingresar("Fondos sin asignar", "100", null, fechaMes);

    comprobarMovimiento(ingreso, INGRESO, sobre, "40", corregida);
    comprobarEstado(sinAsignar, Map.of(sobre, saldo), mensual(sobre, automatico));
  }

  @Test
  void unaCoberturaEditadaSeComputaUnaSolaVezPorSuImporteFinal() {
    Long sobre = crearSobre("Sobre");
    guardarIngresoSinDispararAsignaciones("200", fechaMes);
    Long gasto = gastar("Gasto original", "40", sobre, fechaMes);
    Long operacion = jdbc.sql("SELECT operacion_id FROM movimientos_presupuesto WHERE movimiento_id = :gasto")
        .param("gasto", gasto).query(Long.class).single();

    editar(gasto, GASTO, "60", sobre, fechaMes);
    comprobarMovimiento(gasto, GASTO, sobre, "60", fechaMes);
    var original = apunte(sobre, "ASIGNACION", "Cobertura automática de gasto", "40", gasto);
    var compensacion = apunte(sobre, "RETIRADA", "Compensación de edición: " + operacion, "-40", gasto);
    var corregida = apunte(sobre, "ASIGNACION", "Cobertura automática de gasto", "60", gasto);
    comprobarEstado("140", Map.of(sobre, "0"), original, compensacion, corregida);

    asignaciones.procesarAsignacionesMensuales(usuarioId);

    comprobarEstado("100", Map.of(sobre, "40"), original, compensacion, corregida, mensual(sobre, "40"));
  }

  @ParameterizedTest
  @EnumSource(TipoMovimiento.class)
  void moverUnGastoConCoberturaMixtaRecalculaLosCuatroSobresSinContarRestituciones(TipoMovimiento tipoFinal) {
    Long primerDonante = crearSobre("Primer donante", "80", "0", 1);
    Long segundoDonante = crearSobre("Segundo donante", "80", "0", 2);
    Long anterior = crearSobre("Destino anterior", "80", "0", 3);
    Long destino = crearSobre("Destino nuevo", "80", "0", 3);
    ingresar("Fondos del primer donante", "100", primerDonante, fechaAnterior);
    ingresar("Fondos del segundo donante", "100", segundoDonante, fechaAnterior);
    Long gasto = gastar("Gasto original", "60", anterior, fechaMes,
        new CoberturaMovimientoRequest(primerDonante, euros("20")),
        new CoberturaMovimientoRequest(segundoDonante, euros("40")));
    var apuntes = new ArrayList<>(List.of(
        apunte(primerDonante, "TRANSFERENCIA", "Cobertura de gasto", "-20", gasto),
        apunte(anterior, "TRANSFERENCIA", "Cobertura de gasto", "20", gasto),
        apunte(segundoDonante, "TRANSFERENCIA", "Cobertura de gasto", "-40", gasto),
        apunte(anterior, "TRANSFERENCIA", "Cobertura de gasto", "40", gasto)));
    comprobarEstado("0", Map.of(primerDonante, "80", segundoDonante, "60", anterior, "0", destino, "0"),
        apuntes.toArray(Apunte[]::new));
    var operaciones = jdbc.sql("""
        SELECT DISTINCT operacion_id FROM movimientos_presupuesto
        WHERE movimiento_id = :gasto AND usuario_id = :usuario ORDER BY operacion_id
        """).param("gasto", gasto).param("usuario", usuarioId).query(Long.class).list();
    assertThat(operaciones).hasSize(2);
    String primeraCompensacion = "Compensación de edición: " + operaciones.getFirst();
    String segundaCompensacion = "Compensación de edición: " + operaciones.getLast();
    apuntes.addAll(List.of(
        apunte(anterior, "TRANSFERENCIA", segundaCompensacion, "-40", gasto),
        apunte(segundoDonante, "TRANSFERENCIA", segundaCompensacion, "40", gasto),
        apunte(anterior, "TRANSFERENCIA", primeraCompensacion, "-20", gasto),
        apunte(primerDonante, "TRANSFERENCIA", primeraCompensacion, "20", gasto)));

    if (tipoFinal == GASTO) {
      movimientos.actualizarMovimiento(usuarioId, gasto, new MovimientoRequest(
          "Gasto trasladado", euros("30"), GASTO, fechaMes, destino,
          List.of(new CoberturaMovimientoRequest(primerDonante, euros("30")))));
      apuntes.add(apunte(primerDonante, "TRANSFERENCIA", "Cobertura de gasto", "-30", gasto));
      apuntes.add(apunte(destino, "TRANSFERENCIA", "Cobertura de gasto", "30", gasto));
      comprobarEstado("0", Map.of(primerDonante, "70", segundoDonante, "100", anterior, "0", destino, "0"),
          apuntes.toArray(Apunte[]::new));
    } else {
      editar(gasto, INGRESO, "30", destino, fechaMes);
      comprobarEstado("0", Map.of(primerDonante, "100", segundoDonante, "100", anterior, "0", destino, "30"),
          apuntes.toArray(Apunte[]::new));
    }
    comprobarMovimiento(gasto, tipoFinal, destino, "30", fechaMes);

    ingresar("Fondos para completar el mes", "300", null, fechaMes);

    apuntes.addAll(List.of(mensual(primerDonante, "80"), mensual(segundoDonante, "80"),
        mensual(anterior, "80"), mensual(destino, "50")));
    comprobarEstado("10", Map.of(primerDonante, tipoFinal == GASTO ? "150" : "180",
        segundoDonante, "180", anterior, "80", destino, tipoFinal == GASTO ? "50" : "80"),
        apuntes.toArray(Apunte[]::new));
  }

  @Test
  void unIngresoSinSobreConFechaAnteriorSoloPuedeCompletarAsignacionesDelMesActual() {
    Long sobre = crearSobre("Sobre");
    Long ingreso = ingresar("Ingreso anterior registrado hoy", "130", null, fechaAnterior);

    comprobarMovimiento(ingreso, INGRESO, null, "130", fechaAnterior);
    comprobarEstado("30", Map.of(sobre, "100"), mensual(sobre, "100"));
    assertThat(jdbc.sql("SELECT fecha FROM movimientos_presupuesto WHERE usuario_id = :usuario")
        .param("usuario", usuarioId).query(LocalDate.class).list())
        .singleElement().satisfies(fecha -> assertThat(YearMonth.from(fecha)).isEqualTo(periodo));
  }

  @Test
  void elAbonoInicialDeUnIngresoRecurrenteCompletaLasAsignacionesPendientesDelMes() {
    Long sobre = crearSobre("Sobre pendiente");

    ingresos.crearIngreso(usuarioId, new IngresoRequest("Abono inicial", euros("60")));

    assertThat(jdbc.sql("""
        SELECT tipo, importe, sobre_id FROM movimientos WHERE usuario_id = :usuario AND concepto = 'Abono inicial'
        """).param("usuario", usuarioId).query().listOfRows()).singleElement().satisfies(fila ->
        assertThat(fila).containsEntry("tipo", "INGRESO").containsEntry("importe", euros("60"))
            .containsEntry("sobre_id", null));
    comprobarEstado("0", Map.of(sobre, "60"), mensual(sobre, "60"));
  }

  @Test
  void alCrearUnSobreLaAsignacionInicialCuentaYLaAutomaticaRespetaLaPrioridadGlobal() {
    Long prioritario = crearSobre("Sobre prioritario", "80", "0", 1);
    guardarIngresoSinDispararAsignaciones("100", fechaMes);

    Long nuevo = crearSobre("Sobre nuevo", "60", "10", 2);

    comprobarEstado("0", Map.of(prioritario, "80", nuevo, "20"),
        apunte(nuevo, "ASIGNACION", "Asignación inicial: Sobre nuevo", "10", null),
        mensual(prioritario, "80"), mensual(nuevo, "10"));
    asignaciones.procesarAsignacionesMensuales(usuarioId);
    comprobarEstado("0", Map.of(prioritario, "80", nuevo, "20"),
        apunte(nuevo, "ASIGNACION", "Asignación inicial: Sobre nuevo", "10", null),
        mensual(prioritario, "80"), mensual(nuevo, "10"));
  }

  @Test
  void editarLaFechaDeUnaCoberturaLaSacaDelPeriodoSinCrearAsignacionesVencidas() {
    Long sobre = crearSobre("Sobre");
    guardarIngresoSinDispararAsignaciones("200", fechaMes);
    Long gasto = gastar("Gasto original", "40", sobre, fechaMes);
    Long operacion = jdbc.sql("SELECT operacion_id FROM movimientos_presupuesto WHERE movimiento_id = :gasto")
        .param("gasto", gasto).query(Long.class).single();

    editar(gasto, GASTO, "60", sobre, fechaAnterior);
    asignaciones.procesarAsignacionesMensuales(usuarioId);

    comprobarMovimiento(gasto, GASTO, sobre, "60", fechaAnterior);
    comprobarEstado("40", Map.of(sobre, "100"),
        apunte(sobre, "ASIGNACION", "Cobertura automática de gasto", "40", gasto),
        apunte(sobre, "RETIRADA", "Compensación de edición: " + operacion, "-40", gasto),
        apunte(sobre, "ASIGNACION", "Cobertura automática de gasto", "60", gasto),
        mensual(sobre, "100"));
  }

  @Test
  void reintentarLaMismaObligacionInicialYLaAsignacionNoDuplicaApuntes() {
    Long sobre = crearSobre("Sobre pendiente");
    Long ingreso = ingresos.crearIngreso(usuarioId, new IngresoRequest("Abono inicial", euros("60"))).id();
    Long ejecucion = jdbc.sql("SELECT id FROM ingresos_recurrentes_ejecuciones WHERE ingreso_recurrente_id = :ingreso")
        .param("ingreso", ingreso).query(Long.class).single();

    assertThat(ejecucionesIngreso.procesarEjecucionInicial(ejecucion, fechaMes)).isFalse();
    asignaciones.procesarAsignacionesMensuales(usuarioId);
    asignaciones.procesarAsignacionesMensuales(usuarioId);

    assertThat(jdbc.sql("SELECT importe FROM movimientos WHERE ingreso_recurrente_id = :ingreso")
        .param("ingreso", ingreso).query(BigDecimal.class).list()).containsExactly(euros("60"));
    comprobarEstado("0", Map.of(sobre, "60"), mensual(sobre, "60"));
  }

  private void guardarPrevision(String nombre, String importe, LocalDate creacion) {
    assertThat(jdbc.sql("""
        INSERT INTO ingresos_recurrentes (usuario_id, nombre, importe, dia_mes, activo, fecha_creacion, fecha_alta_negocio)
        VALUES (:usuario, :nombre, :importe, 1, true, CAST(:creacion AS timestamp) AT TIME ZONE 'Europe/Madrid', CAST(:creacion AS date))
        """).param("usuario", usuarioId).param("nombre", nombre).param("importe", euros(importe))
        .param("creacion", creacion.atStartOfDay()).update()).isOne();
  }

  private void guardarIngresoSinDispararAsignaciones(String importe, LocalDate efectiva) {
    assertThat(jdbc.sql("""
        INSERT INTO movimientos (usuario_id, tipo, concepto, importe, fecha)
        VALUES (:usuario, 'INGRESO', 'Fondos ya contabilizados', :importe, :fecha)
        """).param("usuario", usuarioId).param("importe", euros(importe)).param("fecha", efectiva).update()).isOne();
  }

  private Long crearSobre(String nombre) {
    return crearSobre(nombre, "100", "0", 2);
  }

  private Long crearSobre(String nombre, String mensual, String inicial, int prioridad) {
    return sobres.crearSobre(usuarioId, new CrearSobreRequest(
        nombre, null, null, null, euros(inicial), euros(mensual), prioridad)).id();
  }

  private void cambiarPresupuesto(Long sobre, String importe) {
    sobres.actualizarSobre(usuarioId, sobre,
        new ActualizarSobreRequest("Sobre que cambia", null, null, null, euros(importe), 2));
    assertThat(jdbc.sql("SELECT presupuesto_mensual FROM sobres WHERE id = :sobre AND usuario_id = :usuario")
        .param("sobre", sobre).param("usuario", usuarioId).query(BigDecimal.class).single())
        .isEqualByComparingTo(importe);
  }

  private Long ingresar(String concepto, String importe, Long sobre, LocalDate efectiva) {
    return movimientos.crearMovimiento(usuarioId,
        new MovimientoRequest(concepto, euros(importe), INGRESO, efectiva, sobre, List.of())).id();
  }

  private Long gastar(String concepto, String importe, Long sobre, LocalDate efectiva,
      CoberturaMovimientoRequest... coberturas) {
    return movimientos.crearMovimiento(usuarioId,
        new MovimientoRequest(concepto, euros(importe), GASTO, efectiva, sobre, List.of(coberturas))).id();
  }

  private void editar(Long movimiento, TipoMovimiento tipo, String importe, Long sobre, LocalDate efectiva) {
    movimientos.actualizarMovimiento(usuarioId, movimiento,
        new MovimientoRequest("Movimiento corregido", euros(importe), tipo, efectiva, sobre, List.of()));
  }

  private void asignar(Long sobre, String importe, String concepto) {
    presupuesto.asignar(usuarioId, new AsignarPresupuestoRequest(sobre, euros(importe), concepto));
  }

  private void transferir(Long origen, Long destino, String importe, String concepto) {
    presupuesto.transferir(usuarioId, new TransferirPresupuestoRequest(origen, destino, euros(importe), concepto));
  }

  private void comprobarMovimiento(Long movimiento, TipoMovimiento tipo, Long sobre, String importe, LocalDate fecha) {
    var fila = jdbc.sql("""
        SELECT sobre_id, tipo, importe, fecha FROM movimientos WHERE id = :id AND usuario_id = :usuario
        """).param("id", movimiento).param("usuario", usuarioId).query(ApunteFinanciero.class).single();
    assertThat(fila).isEqualTo(new ApunteFinanciero(sobre, tipo.name(), euros(importe), fecha));
  }

  private void comprobarEstado(String sinAsignar, Map<Long, String> saldosSobres, Apunte... esperados) {
    var saldos = presupuesto.consultarSaldos(usuarioId);
    var apuntes = jdbc.sql("""
        SELECT sobre_id, tipo, concepto, importe, movimiento_id FROM movimientos_presupuesto
        WHERE usuario_id = :usuario ORDER BY id
        """).param("usuario", usuarioId).query(Apunte.class).list();
    assertAll(
        () -> assertThat(saldos.sinAsignar()).as("dinero sin asignar").isEqualByComparingTo(sinAsignar),
        () -> {
          assertThat(saldos.saldosSobres()).containsOnlyKeys(saldosSobres.keySet());
          saldosSobres.forEach((id, saldo) -> assertThat(saldos.saldosSobres().get(id))
              .as("saldo real del sobre %s", id).isEqualByComparingTo(saldo));
        },
        () -> assertThat(apuntes).as("apuntes presupuestarios persistidos").containsExactly(esperados));
  }

  private Apunte mensual(Long sobre, String importe) {
    return apunte(sobre, "ASIGNACION", "Asignación mensual " + periodo, importe, null);
  }

  private static Apunte apunte(Long sobre, String tipo, String concepto, String importe, Long movimiento) {
    return new Apunte(sobre, tipo, concepto, euros(importe), movimiento);
  }

  private static BigDecimal euros(String importe) {
    return new BigDecimal(importe).setScale(2);
  }

  private record Apunte(Long sobreId, String tipo, String concepto, BigDecimal importe, Long movimientoId) {}
  private record ApunteFinanciero(Long sobreId, String tipo, BigDecimal importe, LocalDate fecha) {}
}
