package com.example.demo.rendimiento;

import static com.example.demo.movimiento.TipoMovimiento.GASTO;
import static com.example.demo.movimiento.TipoMovimiento.INGRESO;
import static com.example.demo.rendimiento.MedidorSql.Tipo.AUXILIAR;
import static com.example.demo.rendimiento.MedidorSql.Tipo.ESCRITURA;
import static com.example.demo.rendimiento.MedidorSql.Tipo.LECTURA;
import static com.example.demo.rendimiento.MedidorSql.Tipo.SECUENCIA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import com.example.demo.exception.CoberturaInsuficienteException;
import com.example.demo.gasto.GastoRecurrenteEjecucionIntento;
import com.example.demo.gasto.GastoRecurrenteEjecucionIntentoService;
import com.example.demo.gasto.GastoRecurrenteEjecucionService;
import com.example.demo.gasto.GastoService;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionService;
import com.example.demo.movimiento.MovimientoService;
import com.example.demo.movimiento.dto.CoberturaMovimientoRequest;
import com.example.demo.movimiento.dto.MovimientoRequest;
import com.example.demo.notificacion.NotificacionService;
import com.example.demo.notificacion.TipoNotificacion;
import com.example.demo.presupuesto.AsignacionMensualService;
import com.example.demo.presupuesto.MovimientoPresupuestoService;
import com.example.demo.presupuesto.ResumenPresupuestoService;
import com.example.demo.presupuesto.dto.ResumenPresupuestoResponse;
import com.example.demo.sobre.Sobre;
import com.example.demo.sobre.SobreRepository;
import com.example.demo.sobre.dto.SaldoSobreResponse;
import com.example.demo.support.IsolatedPostgres;
import com.example.demo.support.RelojPruebas;
import com.example.demo.usuario.BloqueoFinancieroUsuario;

@SpringBootTest
@IsolatedPostgres
@Import({MedidorSql.Configuracion.class, RelojPruebas.Configuracion.class})
class RendimientoConsultasTests {
  private static final Instant INSTANTE = Instant.parse("2026-03-31T21:00:00Z");
  private static final LocalDate HOY = LocalDate.of(2026, 3, 31);
  private static final LocalDate FEBRERO = LocalDate.of(2026, 2, 28);

  @Autowired private JdbcTemplate jdbc;
  @Autowired private RelojPruebas reloj;
  @Autowired private PlatformTransactionManager gestor;
  @Autowired private EntityManagerFactory entidades;
  @Autowired private BloqueoFinancieroUsuario bloqueo;
  @Autowired private MovimientoPresupuestoService presupuesto;
  @Autowired private ResumenPresupuestoService resumen;
  @Autowired private AsignacionMensualService asignaciones;
  @Autowired private MovimientoService movimientos;
  @Autowired private GastoService gastos;
  @Autowired private GastoRecurrenteEjecucionService generarGasto;
  @Autowired private IngresoRecurrenteEjecucionService generarIngreso;
  @Autowired private GastoRecurrenteEjecucionIntentoService ejecutarGasto;
  @Autowired private NotificacionService avisos;
  @Autowired private SobreRepository sobreRepository;

  @Test
  void elMedidorSeparaConsultasMayusculasCteEscriturasSecuenciasYControl() {
    long u = usuario();
    var m = MedidorSql.medir(() -> {
      long cantidad = jdbc.queryForObject("""
          WiTh propios AS (SeLeCt id FROM usuarios WHERE id=?) SeLeCt count(*) FROM propios
          """, Long.class, u);
      jdbc.queryForObject("SELECT NEXTVAL('operacion_presupuesto_seq')", Long.class);
      jdbc.queryForObject("SHOW transaction_isolation", String.class);
      jdbc.batchUpdate("update usuarios set nombre=? where id=?",
          List.of(new Object[]{"Anterior", u}, new Object[]{"Posterior", u}));
      return cantidad;
    });
    imprimir("control del medidor JDBC", m);
    assertThat(m.resultado()).isOne();
    assertThat(m.contar(LECTURA)).isOne();
    assertThat(m.contar(ESCRITURA)).isEqualTo(2);
    assertThat(m.contar(SECUENCIA)).isOne();
    assertThat(m.contar(AUXILIAR)).isOne();
    assertThat(jdbc.queryForObject("select nombre from usuarios where id=?", String.class, u)).isEqualTo("Posterior");
  }

  @ParameterizedTest
  @ValueSource(ints = {4, 16, 40})
  void saldosYResumenConHastaTresConsultasYLosMismosImportes(int cantidad) {
    try (var tiempo = reloj.fijar(INSTANTE)) {
      long u = usuario();
      var ids = sobres(u, cantidad, 0);
      long primero = ids.get(0);
      long inactivo = ids.get(1);
      jdbc.update("update sobres set activo=false where id=?", inactivo);
      movimiento(u, null, "INGRESO", 100, FEBRERO);
      movimiento(u, primero, "INGRESO", 20, FEBRERO);
      movimiento(u, primero, "GASTO", 7, HOY);
      movimiento(u, inactivo, "INGRESO", 10, FEBRERO);
      movimiento(u, inactivo, "GASTO", 2, FEBRERO);
      partida(u, primero, null, "ASIGNACION", 18, HOY);
      partida(u, primero, null, "RETIRADA", -3, HOY);
      partida(u, inactivo, null, "ASIGNACION", 4, FEBRERO);
      long ajeno = usuario();
      long ajenoSobre = sobres(ajeno, 1, 0).getFirst();
      movimiento(ajeno, ajenoSobre, "INGRESO", 500, HOY);
      partida(ajeno, ajenoSobre, null, "ASIGNACION", 256, HOY);

      var individual = MedidorSql.medir(() -> presupuesto.consultarSaldoSobre(u, primero));
      var saldos = MedidorSql.medir(() -> presupuesto.consultarSaldos(u));
      var libre = MedidorSql.medir(() -> presupuesto.consultarSaldoSinAsignar(u));
      var estado = MedidorSql.medir(() -> resumen.consultarResumen(u));
      imprimir("saldo individual " + cantidad, individual);
      imprimir("saldos " + cantidad, saldos);
      imprimir("sin asignar " + cantidad, libre);
      imprimir("resumen " + cantidad, estado);
      assertThat(individual.resultado()).isEqualByComparingTo("28");
      assertThat(libre.resultado()).isEqualByComparingTo("81");
      assertThat(saldos.resultado().sinAsignar()).isEqualByComparingTo("81");
      assertThat(saldos.resultado().saldosSobres().keySet()).containsExactlyInAnyOrderElementsOf(ids);
      assertThat(estado.resultado().saldoTotal()).isEqualByComparingTo("121");
      assertThat(estado.resultado().saldoSinAsignar()).isEqualByComparingTo("81");
      assertThat(estado.resultado().sobres()).extracting(SaldoSobreResponse::id).containsExactlyElementsOf(ids);
      for (int i = 0; i < ids.size(); i++) {
        long id = ids.get(i);
        var esperado = switch (i) {
          case 0 -> filaResumen(id, 7, 28, 10, 38);
          case 1 -> filaResumen(id, 0, 12, 0, 12);
          default -> filaResumen(id, 0, 0, 0, 0);
        };
        assertThat(estado.resultado().sobres().get(i)).usingRecursiveComparison()
            .withComparatorForType(BigDecimal::compareTo, BigDecimal.class).isEqualTo(esperado);
        assertThat(saldos.resultado().saldosSobres().get(id)).isEqualByComparingTo(esperado.saldo());
      }

      assertAll(
          () -> assertThat(individual.contar(LECTURA)).as("saldo individual").isBetween(1L, 3L),
          () -> assertThat(saldos.contar(LECTURA)).as("saldos por sobre").isBetween(1L, 3L),
          () -> assertThat(libre.contar(LECTURA)).as("dinero sin asignar").isBetween(1L, 3L),
          () -> assertThat(estado.contar(LECTURA)).as("resumen").isBetween(1L, 3L));
    }
  }

  void saldosSinSobresConservanElTotalYExcluyenPartidasDeSobresAjenos() {
    try (var tiempo = reloj.fijar(INSTANTE)) {
      long u = usuario();
      long otro = usuario();
      long ajeno = sobres(otro, 1, 0).getFirst();
      movimiento(u, null, "INGRESO", 100, HOY);
      movimiento(u, ajeno, "INGRESO", 20, HOY);
      partida(u, ajeno, null, "ASIGNACION", 5, HOY);

      var saldos = presupuesto.consultarSaldos(u);
      assertThat(saldos.saldosSobres()).isEmpty();
      assertThat(saldos.sinAsignar()).isEqualByComparingTo("120");
      assertThat(presupuesto.consultarSaldoSinAsignar(u)).isEqualByComparingTo("120");
      var respuesta = resumen.consultarResumen(u);
      assertThat(respuesta.saldoTotal()).isEqualByComparingTo("120");
      assertThat(respuesta.saldoSinAsignar()).isEqualByComparingTo("120");
      assertThat(respuesta.sobres()).isEmpty();
      assertThatThrownBy(() -> presupuesto.consultarSaldoSobre(u, ajeno))
          .isInstanceOfSatisfying(ResponseStatusException.class, ex -> assertThat(ex.getStatusCode().value()).isEqualTo(404));
    }
  }

  @Test
  void resumenCorrespondeAUnaSolaInstantaneaConUnaEscrituraConfirmadaEntreLecturas() throws Exception {
    try (var tiempo = reloj.fijar(INSTANTE); var hilos = Executors.newSingleThreadExecutor()) {
      long u = usuario();
      long s = sobres(u, 1, 0).getFirst();
      movimiento(u, null, "INGRESO", 100, HOY);
      var antes = resumen.consultarResumen(u);
      var primeraLectura = new CountDownLatch(1);
      var abonoConfirmado = new CountDownLatch(1);

      var leyendo = hilos.submit(() -> {
        try (var relojLector = reloj.fijar(INSTANTE)) {
          var primera = new AtomicBoolean(true);
          return MedidorSql.observar(() -> resumen.consultarResumen(u), sentencia -> {
            // La validación inicial del usuario todavía no ha leído ningún saldo.
            if (sentencia.leeHistorialFinanciero() && primera.getAndSet(false)) {
              primeraLectura.countDown();
              esperar(abonoConfirmado);
            }
          });
        }
      });
      try {
        esperar(primeraLectura);
        movimientos.crearMovimiento(u, new MovimientoRequest("abono concurrente", importe(40), INGRESO, HOY, s, null));
      } finally {
        abonoConfirmado.countDown();
      }
      var durante = leyendo.get(15, TimeUnit.SECONDS);
      var despues = resumen.consultarResumen(u);
      assertThat(totales(antes)).containsExactly(importe(100), importe(100), importe(0));
      assertThat(totales(despues)).containsExactly(importe(140), importe(100), importe(40));
      System.out.printf("M6 instantáneas [total, libre, sobre] antes=%s concurrente=%s después=%s%n",
          totales(antes), totales(durante), totales(despues));
      assertThat(totales(durante)).isEqualTo(totales(antes));
    }
  }

  @Test
  void paginaYRecuentoDelHistorialCompartenInstantanea() throws Exception {
    try (var tiempo = reloj.fijar(INSTANTE); var hilos = Executors.newSingleThreadExecutor()) {
      long u = usuario();
      long s = sobres(u, 1, 0).getFirst();
      for (int i = 0; i < 10; i++) movimiento(u, s, "INGRESO", 2, HOY);
      var antes = presupuesto.consultarHistorialSobre(u, s, 0);
      var paginaLeida = new CountDownLatch(1);
      var abonoConfirmado = new CountDownLatch(1);
      var leyendo = hilos.submit(() -> {
        var primera = new AtomicBoolean(true);
        return MedidorSql.observar(() -> presupuesto.consultarHistorialSobre(u, s, 0), sentencia -> {
          if (sentencia.leeHistorialFinanciero() && primera.getAndSet(false)) {
            paginaLeida.countDown();
            esperar(abonoConfirmado);
          }
        });
      });
      try {
        esperar(paginaLeida);
        movimientos.crearMovimiento(u, new MovimientoRequest("abono concurrente", importe(40), INGRESO, HOY, s, null));
      } finally {
        abonoConfirmado.countDown();
      }
      var durante = leyendo.get(15, TimeUnit.SECONDS);
      assertThat(antes.getTotalElements()).isEqualTo(10);
      assertThat(durante.getContent()).isEqualTo(antes.getContent());
      assertThat(durante.getTotalElements()).isEqualTo(10);
      assertThat(presupuesto.consultarHistorialSobre(u, s, 0).getTotalElements()).isEqualTo(11);
    }
  }

  @ParameterizedTest
  @CsvSource({"4, 65", "16, 640", "40, 0"})
  void asignacionesConHastaSeisLecturasYElMismoReparto(int cantidad, int fondos) {
    try (var tiempo = reloj.fijar(INSTANTE)) {
      long u = usuario();
      var ids = sobres(u, cantidad, 40);
      jdbc.update("update sobres set prioridad=1 where id in (?,?)", ids.get(1), ids.get(2));
      if (fondos > 0) movimiento(u, null, "INGRESO", fondos, HOY);

      var primera = MedidorSql.medir(() -> { asignaciones.procesarAsignacionesMensuales(u); return null; });
      var repeticion = MedidorSql.medir(() -> { asignaciones.procesarAsignacionesMensuales(u); return null; });
      imprimir("mensual " + cantidad + " sobres, fondos=" + fondos, primera);
      imprimir("mensual idempotente " + cantidad, repeticion);
      var apuntes = filas("select sobre_id, importe, fecha, tipo from movimientos_presupuesto where usuario_id=? order by id", u);
      if (fondos == 65) {
        assertThat(apuntes).extracting(f -> f.get("sobre_id")).containsExactly(ids.get(1), ids.get(2));
        assertThat(apuntes).extracting(f -> f.get("importe")).containsExactly(importe(40), importe(25));
      } else if (fondos == 0) {
        assertThat(apuntes).isEmpty();
      } else {
        assertThat(apuntes).extracting(f -> f.get("sobre_id")).startsWith(ids.get(1), ids.get(2))
            .containsExactlyInAnyOrderElementsOf(ids);
        assertThat(apuntes).allSatisfy(f -> assertThat(f.get("importe")).isEqualTo(importe(40)));
      }
      assertThat(apuntes).allSatisfy(f -> assertThat(f)
          .containsEntry("tipo", "ASIGNACION").containsEntry("fecha", java.sql.Date.valueOf(HOY)));
      assertThat(jdbc.queryForObject("select count(*) from sobres where usuario_id=? and periodo_asignacion='2026-03'",
          Long.class, u)).isEqualTo((long) cantidad);
      assertThat(presupuesto.consultarSaldoSinAsignar(u)).isZero();
      assertThat(repeticion.contar(SECUENCIA)).isZero();
      assertAll(
          () -> assertThat(primera.contar(LECTURA)).as("lecturas de reparto").isBetween(1L, 6L),
          () -> assertThat(repeticion.contar(LECTURA)).as("lecturas de un ciclo repetido").isBetween(1L, 6L));
    }
  }

  @Test
  void asignacionAgrupaNetoPositivoPorMovimientoYRespetaLaFechaEditada() {
    try (var tiempo = reloj.fijar(INSTANTE)) {
      long u = usuario();
      long destino = sobres(u, 1, 60).getFirst();
      long donante = sobres(u, 1, 0).getFirst();
      movimiento(u, null, "INGRESO", 200, HOY);
      movimiento(u, donante, "INGRESO", 100, FEBRERO);
      var gasto = movimientos.crearMovimiento(u, gasto(40, HOY, destino, null));
      movimientos.actualizarMovimiento(u, gasto.id(), gasto(40, FEBRERO, destino, null));
      long parcial = movimiento(u, destino, "GASTO", 5, HOY);
      partida(u, destino, parcial, "ASIGNACION", 12, FEBRERO);
      partida(u, destino, parcial, "RETIRADA", -7, FEBRERO);
      long negativo = movimiento(u, donante, "GASTO", 5, HOY);
      partida(u, destino, negativo, "ASIGNACION", 4, HOY);
      partida(u, destino, negativo, "RETIRADA", -12, HOY);
      partida(u, destino, null, "ASIGNACION", 10, HOY);
      var vinculadas = filas("select * from movimientos_presupuesto where usuario_id=? and movimiento_id is not null order by id", u);

      asignaciones.procesarAsignacionesMensuales(u);
      asignaciones.procesarAsignacionesMensuales(u);

      assertThat(filas("select * from movimientos_presupuesto where usuario_id=? and movimiento_id is not null order by id", u))
          .isEqualTo(vinculadas);
      assertThat(filas("select importe from movimientos_presupuesto where usuario_id=? and movimiento_id is null order by id", u))
          .extracting(f -> f.get("importe")).containsExactly(importe(10), importe(45));
      assertThat(presupuesto.consultarSaldoSobre(u, destino)).isEqualByComparingTo("47");
      assertThat(presupuesto.consultarSaldoSinAsignar(u)).isEqualByComparingTo("108");
    }
  }

  @Test
  void unErrorEnElSegundoApunteRevierteTodoElCicloMensual() {
    try (var tiempo = reloj.fijar(INSTANTE)) {
      long u = usuario();
      var ids = sobres(u, 2, 50);
      movimiento(u, null, "INGRESO", 100, HOY);
      var antes = estado(u);
      jdbc.execute("""
          create function m6_fallo_segundo_apunte() returns trigger language plpgsql as $$
          begin
            if NEW.usuario_id = %d and NEW.sobre_id = %d then
              if not exists (select 1 from movimientos_presupuesto where usuario_id=%d and sobre_id=%d) then
                raise exception 'M6 no se escribió el primer apunte';
              end if;
              raise exception 'M6 fallo sintético del segundo apunte';
            end if;
            return NEW;
          end $$
          """.formatted(u, ids.get(1), u, ids.get(0)));
      try {
        jdbc.execute("""
            create trigger m6_fallo_segundo before insert on movimientos_presupuesto
            for each row execute function m6_fallo_segundo_apunte()
            """);
        assertThatThrownBy(() -> asignaciones.procesarAsignacionesMensuales(u))
            .hasStackTraceContaining("M6 fallo sintético del segundo apunte");
        assertThat(estado(u)).isEqualTo(antes);
        assertThat(presupuesto.consultarSaldoSinAsignar(u)).isEqualByComparingTo("100");
      } finally {
        jdbc.execute("drop trigger if exists m6_fallo_segundo on movimientos_presupuesto");
        jdbc.execute("drop function m6_fallo_segundo_apunte()");
      }
    }
  }

  @Test
  void dosCiclosMensualesEsperanC2YNoDuplicanApuntes() throws Exception {
    long u = usuario();
    var ids = sobres(u, 2, 40);
    movimiento(u, null, "INGRESO", 75, HOY);

    competirBajoC2(u, () -> { asignaciones.procesarAsignacionesMensuales(u); return true; });

    var apuntes = filas("select sobre_id, importe from movimientos_presupuesto where usuario_id=? order by id", u);
    assertThat(apuntes).extracting(f -> f.get("sobre_id")).containsExactlyElementsOf(ids);
    assertThat(apuntes).extracting(f -> f.get("importe")).containsExactly(importe(40), importe(35));
    assertThat(presupuesto.consultarSaldoSinAsignar(u)).isZero();
  }

  @Test
  void coberturaAgrupaSaldosYTieneElMismoCosteConSobresNoImplicados() {
    try (var tiempo = reloj.fijar(INSTANTE)) {
      var pequena = medirCobertura(4);
      var grande = medirCobertura(40);
      assertAll(
          () -> assertThat(grande.consultasFinancieras()).as("lecturas de saldo y titularidad").isLessThanOrEqualTo(12),
          () -> assertThat(financierasAntesDelPrimerApunte(grande)).as("lecturas en preparación").isLessThanOrEqualTo(6),
          () -> assertThat(grande.consultasFinancieras()).as("coste al añadir sobres no implicados")
              .isLessThanOrEqualTo(pequena.consultasFinancieras() + 1));
    }
  }

  @Test
  void editarElConceptoConUnoODoceDonantesMantieneAcotadasLasLecturas() {
    try (var tiempo = reloj.fijar(INSTANTE)) {
      var unDonante = medirEdicionConDonantes(1);
      var doceDonantes = medirEdicionConDonantes(12);
      assertAll(
          () -> assertThat(doceDonantes.contar(LECTURA)).as("lecturas con 12 donantes y 24 sobres")
              .isLessThanOrEqualTo(8),
          () -> assertThat(doceDonantes.contar(LECTURA)).as("crecimiento al variar solo los donantes")
              .isLessThanOrEqualTo(unDonante.contar(LECTURA) + 1));
    }
  }

  @Test
  void elRepositorioDeCoberturasAdmiteMasIdsQueElLimiteJdbcConUnSoloArray() {
    long u = usuario();
    var propios = sobres(u, 2, 0);
    long inactivo = propios.getLast();
    long ajeno = sobres(usuario(), 1, 0).getFirst();
    jdbc.update("update sobres set activo=false where id=?", inactivo);
    var solicitados = new ArrayList<>(List.of(propios.getFirst(), inactivo, ajeno, propios.getFirst()));
    for (long inexistente = -1; solicitados.size() < 65_536; inexistente--) {
      solicitados.add(inexistente);
    }

    var m = MedidorSql.medir(() -> sobreRepository.findAllByUsuario_IdAndIdIn(u, solicitados));
    imprimir("cobertura repositorio con " + solicitados.size() + " IDs", m);
    assertThat(m.resultado()).extracting(Sobre::getId).containsExactlyInAnyOrderElementsOf(propios);
    assertThat(m.resultado()).filteredOn(s -> !s.isActivo()).extracting(Sobre::getId).containsExactly(inactivo);
    assertThat(m.sentencias()).singleElement().satisfies(sentencia -> {
      assertThat(sentencia.tipo()).isEqualTo(LECTURA);
      assertThat(sentencia.sql()).containsPattern("\\bany\\s*\\(");
      assertThat(sentencia.sql().chars().filter(c -> c == '?').count()).isEqualTo(2);
    });
    assertThat(sobreRepository.findAllByUsuario_IdAndIdIn(u, List.of())).isEmpty();
  }

  @Test
  void lasCoberturasVaciasDuplicadasOInexistentesMantienenSusValidaciones() {
    try (var tiempo = reloj.fijar(INSTANTE)) {
      long u = usuario();
      var ids = sobres(u, 2, 0);
      long destino = ids.getFirst();
      long donante = ids.getLast();
      movimiento(u, donante, "INGRESO", 20, HOY);
      var antes = estado(u);

      assertThatThrownBy(() -> movimientos.crearMovimiento(u, gasto(10, HOY, destino, List.of())))
          .isInstanceOf(CoberturaInsuficienteException.class);
      assertThatThrownBy(() -> movimientos.crearMovimiento(u, gasto(10, HOY, destino,
          List.of(new CoberturaMovimientoRequest(donante, importe(5)),
              new CoberturaMovimientoRequest(donante, importe(5))))))
          .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("más de una vez");
      assertThatThrownBy(() -> movimientos.crearMovimiento(u, gasto(10, HOY, destino, cobertura(Long.MAX_VALUE, 10))))
          .isInstanceOfSatisfying(ResponseStatusException.class, ex -> assertThat(ex.getStatusCode().value()).isEqualTo(404));
      assertThat(estado(u)).isEqualTo(antes);
    }
  }

  @Test
  void edicionVeLaNeutralizacionYLosMetadatosConservanLasPartidas() {
    try (var tiempo = reloj.fijar(INSTANTE)) {
      long u = usuario();
      var ids = sobres(u, 40, 0);
      long destino = ids.get(0);
      movimiento(u, null, "INGRESO", 25, HOY);
      var anterior = movimientos.crearMovimiento(u, gasto(20, HOY, destino, null));
      var editado = movimientos.actualizarMovimiento(u, anterior.id(), gasto(25, HOY, destino, List.of()));
      assertThat(editado.id()).isEqualTo(anterior.id());
      var antes = estado(u);
      assertThat(antes.financieros()).hasSize(2);
      assertThat(antes.presupuestos()).extracting(f -> f.get("importe"))
          .containsExactly(importe(20), importe(-20), importe(25));
      assertThat(presupuesto.consultarSaldoSinAsignar(u)).isZero();
      assertThat(presupuesto.consultarSaldoSobre(u, destino)).isZero();

      var metadatos = MedidorSql.medir(() ->
          movimientos.actualizarMovimiento(u, anterior.id(), gasto(25, FEBRERO, destino, null)));
      imprimir("edición metadatos 40", metadatos);
      assertThat(metadatos.resultado().id()).isEqualTo(anterior.id());
      assertThat(metadatos.resultado().fecha()).isEqualTo(FEBRERO);
      assertThat(estado(u).presupuestos()).isEqualTo(antes.presupuestos());
      assertThat(estado(u).financieros()).hasSize(2);
      assertThat(presupuesto.consultarSaldoSobre(u, destino)).isZero();
      assertThat(metadatos.consultasFinancieras()).as("lecturas de comprobación final").isLessThanOrEqualTo(8);
    }
  }

  @Test
  void sugerenciasPorSaldoInsuficienteNoConsultanCadaSobrePorSeparado() {
    try (var tiempo = reloj.fijar(INSTANTE)) {
      long u = usuario();
      var ids = sobres(u, 40, 0);
      long destino = ids.getFirst();
      long donante = ids.get(1);
      long inactivo = ids.get(2);
      jdbc.update("update sobres set activo=false where id=?", inactivo);
      movimiento(u, donante, "INGRESO", 20, HOY);
      movimiento(u, inactivo, "INGRESO", 500, HOY);
      var antes = estado(u);

      var m = MedidorSql.medir(() -> {
        try {
          movimientos.crearMovimiento(u, gasto(10, HOY, destino, null));
          throw new AssertionError("El gasto sin cobertura tenía que rechazarse");
        } catch (CoberturaInsuficienteException ex) {
          return ex;
        }
      });
      imprimir("sugerencias de cobertura 40", m);
      assertThat(m.resultado().getImportePendiente()).isEqualByComparingTo("10");
      assertThat(m.resultado().getSobresDisponibles()).singleElement().satisfies(s -> {
        assertThat(s.sobreId()).isEqualTo(donante);
        assertThat(s.saldoDisponible()).isEqualByComparingTo("20");
      });
      assertThat(estado(u)).isEqualTo(antes);
      assertThat(m.contar(ESCRITURA)).isZero();
      assertThat(m.consultasFinancieras()).as("lecturas de preparación y sugerencias")
          .isLessThanOrEqualTo(8);
    }
  }

  @Test
  void unaCoberturaAjenaInactivaOInsuficienteDejaIntactasLasFilas() {
    try (var tiempo = reloj.fijar(INSTANTE)) {
      long u = usuario();
      var ids = sobres(u, 3, 0);
      long destino = ids.get(0);
      long inactivo = ids.get(1);
      long insuficiente = ids.get(2);
      long otro = usuario();
      long ajeno = sobres(otro, 1, 0).getFirst();
      jdbc.update("update sobres set activo=false where id=?", inactivo);
      movimiento(u, inactivo, "INGRESO", 20, HOY);
      movimiento(u, insuficiente, "INGRESO", 1, HOY);
      movimiento(otro, ajeno, "INGRESO", 20, HOY);
      var antes = estado(u);
      var antesAjeno = estado(otro);

      assertThatThrownBy(() -> movimientos.crearMovimiento(u, gasto(10, HOY, destino, cobertura(ajeno, 10))))
          .isInstanceOfSatisfying(ResponseStatusException.class, ex -> assertThat(ex.getStatusCode().value()).isEqualTo(404));
      assertThatThrownBy(() -> movimientos.crearMovimiento(u, gasto(10, HOY, destino, cobertura(inactivo, 10))))
          .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("desactivado");
      assertThatThrownBy(() -> movimientos.crearMovimiento(u, gasto(10, HOY, destino, cobertura(insuficiente, 10))))
          .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("saldo suficiente");
      assertThat(estado(u)).isEqualTo(antes);
      assertThat(estado(otro)).isEqualTo(antesAjeno);
    }
  }

  @ParameterizedTest
  @CsvSource({"gasto, 2, 6", "ingreso, 2, 6", "gasto, 12, 72", "ingreso, 12, 72"})
  void regeneracionSinAltasUsaHastaTresLecturas(String tipo, int configuraciones, int meses) {
    long u = usuario();
    long s = sobres(u, 1, 0).getFirst();
    LocalDate alta = HOY.withDayOfMonth(1).minusMonths(meses - 1L);
    for (int i = 0; i < configuraciones; i++) {
      if (tipo.equals("gasto")) crearGastoRecurrente(u, s, alta);
      else crearIngresoRecurrente(u, alta);
    }
    Callable<Integer> generar = tipo.equals("gasto")
        ? () -> generarGasto.generarObligaciones(u, HOY) : () -> generarIngreso.generarObligaciones(u, HOY);
    assertThat(ejecutar(generar)).isEqualTo(configuraciones * meses);

    var m = MedidorSql.medir(() -> ejecutar(generar));
    imprimir("regenerar " + tipo + " " + configuraciones + "x" + meses, m);
    assertThat(m.resultado()).isZero();
    assertThat(m.contar(ESCRITURA)).isZero();
    assertThat(m.contar(LECTURA)).isBetween(1L, 3L);
  }

  @Test
  void unCicloMasivoDeGastosNoExpandeLasClavesAParametrosJdbc() {
    comprobarCicloMasivo(true);
  }

  @Test
  void unCicloMasivoDeIngresosNoExpandeLasClavesAParametrosJdbc() {
    comprobarCicloMasivo(false);
  }

  @Test
  void recuperaHuecosIntermediosSinReescribirSnapshotsYRespetaVigencia() {
    long u = usuario();
    long s = sobres(u, 1, 0).getFirst();
    LocalDate enero = LocalDate.of(2026, 1, 1);
    long gasto = crearGastoRecurrente(u, s, enero);
    long ingreso = crearIngresoRecurrente(u, enero);
    assertThat(generarGasto.generarObligaciones(u, HOY)).isEqualTo(3);
    assertThat(generarIngreso.generarObligaciones(u, HOY)).isEqualTo(3);
    jdbc.update("""
        update gastos_recurrentes_ejecuciones set estado='PENDIENTE_REVISION', nombre='snapshot anterior', importe=17
        where gasto_recurrente_id=? and periodo=?
        """, gasto, enero);
    jdbc.update("""
        update ingresos_recurrentes_ejecuciones set estado='PENDIENTE_REVISION', nombre='snapshot anterior', importe=19
        where ingreso_recurrente_id=? and periodo=?
        """, ingreso, enero);
    LocalDate periodoFebrero = FEBRERO.withDayOfMonth(1);
    jdbc.update("delete from gastos_recurrentes_ejecuciones where gasto_recurrente_id=? and periodo=?", gasto, periodoFebrero);
    jdbc.update("delete from ingresos_recurrentes_ejecuciones where ingreso_recurrente_id=? and periodo=?", ingreso, periodoFebrero);
    var gastoPrevio = filas("select * from gastos_recurrentes_ejecuciones where gasto_recurrente_id=? order by periodo", gasto);
    var ingresoPrevio = filas("select * from ingresos_recurrentes_ejecuciones where ingreso_recurrente_id=? order by periodo", ingreso);
    long legado = crearGastoRecurrente(u, s, enero);
    jdbc.update("update gastos_recurrentes set origen_vigencia='LEGADA', vencimientos_desde=? where id=?",
        HOY.withDayOfMonth(1), legado);
    long cambiado = crearIngresoRecurrente(u, enero);
    jdbc.update("update ingresos_recurrentes set origen_vigencia='CAMBIO', vencimientos_desde=? where id=?",
        periodoFebrero.withDayOfMonth(15), cambiado);

    assertThat(generarGasto.generarObligaciones(u, HOY)).isEqualTo(2);
    assertThat(generarIngreso.generarObligaciones(u, HOY)).isEqualTo(2);
    assertThat(filas("select * from gastos_recurrentes_ejecuciones where gasto_recurrente_id=? order by periodo", gasto))
        .containsAll(gastoPrevio).hasSize(3).anySatisfy(f -> assertThat(f)
            .containsEntry("periodo", java.sql.Date.valueOf(periodoFebrero))
            .containsEntry("fecha_programada", java.sql.Date.valueOf(FEBRERO))
            .containsEntry("estado", "PENDIENTE").containsEntry("sobre_id", s)
            .containsEntry("importe", importe(10)));
    assertThat(filas("select * from ingresos_recurrentes_ejecuciones where ingreso_recurrente_id=? order by periodo", ingreso))
        .containsAll(ingresoPrevio).hasSize(3).anySatisfy(f -> assertThat(f)
            .containsEntry("periodo", java.sql.Date.valueOf(periodoFebrero))
            .containsEntry("fecha_programada", java.sql.Date.valueOf(periodoFebrero))
            .containsEntry("estado", "PENDIENTE").containsEntry("importe", importe(10)));
    assertThat(filas("select fecha_programada from gastos_recurrentes_ejecuciones where gasto_recurrente_id=?", legado))
        .singleElement().satisfies(f -> assertThat(f).containsEntry("fecha_programada", java.sql.Date.valueOf(HOY)));
    assertThat(filas("select fecha_programada from ingresos_recurrentes_ejecuciones where ingreso_recurrente_id=?", cambiado))
        .singleElement().satisfies(f -> assertThat(f)
            .containsEntry("fecha_programada", java.sql.Date.valueOf(HOY.withDayOfMonth(1))));
    assertThat(generarGasto.generarObligaciones(u, HOY)).isZero();
    assertThat(generarIngreso.generarObligaciones(u, HOY)).isZero();
  }

  @ParameterizedTest
  @ValueSource(strings = {"gasto", "ingreso"})
  void dosGeneracionesEsperanC2YNoDuplicanObligaciones(String tipo) throws Exception {
    long u = usuario();
    long s = sobres(u, 1, 0).getFirst();
    if (tipo.equals("gasto")) crearGastoRecurrente(u, s, LocalDate.of(2026, 1, 1));
    else crearIngresoRecurrente(u, LocalDate.of(2026, 1, 1));

    var resultados = competirBajoC2(u, tipo.equals("gasto")
        ? () -> generarGasto.generarObligaciones(u, HOY) : () -> generarIngreso.generarObligaciones(u, HOY));
    assertThat(resultados).containsExactlyInAnyOrder(3, 0);
  }

  void historialYNotificacionesConservanConsultasOrdenTitularidadYMensajes(int cantidad) {
    long u = usuario();
    long otro = usuario();
    long propio = prepararObligacionGasto(u);
    long ajeno = prepararObligacionGasto(otro);
    long gasto = jdbc.queryForObject("select gasto_recurrente_id from gastos_recurrentes_ejecuciones where id=?",
        Long.class, propio);
    long intentoAjeno = intentos(ajeno, 1).getFirst();
    var idsIntentos = intentos(propio, cantidad);
    jdbc.update("""
        insert into notificaciones(usuario_id,ejecucion_gasto_id,intento_gasto_id,tipo,titulo,mensaje,fecha_creacion)
        select ?,i.ejecucion_id,i.id,'GASTO_RECURRENTE_FALLIDO','M6 título histórico','M6 mensaje histórico',i.fecha_intento
        from gastos_recurrentes_ejecuciones_intentos i where i.ejecucion_id=? order by i.id
        """, u, propio);
    jdbc.update("""
        insert into notificaciones(usuario_id,ejecucion_gasto_id,intento_gasto_id,tipo,titulo,mensaje,fecha_creacion)
        values (?,?,?,'GASTO_RECURRENTE_FALLIDO','M6 título histórico','M6 mensaje histórico',?::timestamptz)
        """, u, ajeno, intentoAjeno, INSTANTE.toString());
    var antes = filas("select * from notificaciones where usuario_id=? order by id", u);

    var historial = MedidorSql.medir(() -> gastos.consultarHistorial(u, gasto));
    var notificaciones = MedidorSql.medir(() -> avisos.consultarNotificaciones(u));
    imprimir("historial " + cantidad, historial);
    imprimir("notificaciones " + (cantidad + 1), notificaciones);
    assertThat(historial.resultado()).extracting(i -> i.id()).containsExactlyElementsOf(idsIntentos);
    assertThat(historial.resultado()).allSatisfy(i -> {
      assertThat(i.ejecucionId()).isEqualTo(propio);
      assertThat(i.fechaIntento()).isEqualTo(LocalDateTime.ofInstant(INSTANTE, RelojPruebas.MADRID));
      assertThat(i.error()).isNotBlank().doesNotContain("M6 marcador arbitrario");
    });
    assertThat(notificaciones.resultado()).extracting(n -> n.id())
        .containsExactlyElementsOf(antes.reversed().stream().map(f -> (Long) f.get("id")).toList());
    var incoherente = notificaciones.resultado().getFirst();
    assertThat(incoherente.ejecucionId()).isNull();
    assertThat(incoherente.intentoId()).isNull();
    assertThat(incoherente.nombreRecurrencia()).isNull();
    assertThat(notificaciones.resultado().subList(1, cantidad + 1)).allSatisfy(n -> {
      assertThat(n.ejecucionId()).isEqualTo(propio);
      assertThat(n.tipo()).isEqualTo(TipoNotificacion.GASTO_RECURRENTE_FALLIDO);
      assertThat(n.nombreRecurrencia()).isEqualTo("Gasto sintético");
      assertThat(n.titulo()).doesNotContain("M6");
      assertThat(n.mensaje()).doesNotContain("M6");
    });
    assertThat(avisos.consultarNotificaciones(otro)).isEmpty();
    assertThatThrownBy(() -> gastos.consultarHistorial(otro, gasto))
        .isInstanceOfSatisfying(ResponseStatusException.class, ex -> assertThat(ex.getStatusCode().value()).isEqualTo(404));
    assertThat(filas("select * from notificaciones where usuario_id=? order by id", u)).isEqualTo(antes);
    assertThat(historial.contar(LECTURA)).isBetween(1L, 2L);
    assertThat(notificaciones.contar(LECTURA)).isEqualTo(1);
  }

  @Test
  void recuperarGastoCuentaFallosSinCargarEntidadesDeIntentos() {
    try (var tiempo = reloj.fijar(INSTANTE)) {
      long u = usuario();
      long obligacion = prepararObligacionGasto(u);
      int fallosPrevios = 120;
      intentos(obligacion, fallosPrevios);
      jdbc.update("update gastos_recurrentes_ejecuciones set numero_intentos=? where id=?", fallosPrevios, obligacion);
      var estadisticas = entidades.unwrap(SessionFactory.class).getStatistics();
      boolean activadas = estadisticas.isStatisticsEnabled();
      estadisticas.setStatisticsEnabled(true);
      long cargas;
      MedidorSql.Medicion<Boolean> m;
      try {
        var entidad = estadisticas.getEntityStatistics(GastoRecurrenteEjecucionIntento.class.getName());
        long antes = entidad.getLoadCount();
        m = MedidorSql.medir(() -> ejecutarGasto.intentarEjecutar(obligacion, HOY));
        cargas = entidad.getLoadCount() - antes;
      } finally {
        estadisticas.setStatisticsEnabled(activadas);
      }

      imprimir("recuperar gasto con " + fallosPrevios + " fallos", m);
      System.out.println("M6 recuperación entidades de intento cargadas=" + cargas);
      assertThat(m.resultado()).isTrue();
      assertThat(avisos.consultarNotificaciones(u)).singleElement().satisfies(n -> {
        assertThat(n.tipo()).isEqualTo(TipoNotificacion.GASTO_RECURRENTE_RECUPERADO);
        assertThat(n.mensaje()).contains(fallosPrevios + " intento(s) fallido(s)");
      });
      assertThat(ejecutarGasto.intentarEjecutar(obligacion, HOY)).isFalse();
      assertThat(filas("select * from movimientos where usuario_id=? and tipo='GASTO'", u)).hasSize(1);
      assertThat(filas("select * from gastos_recurrentes_ejecuciones_intentos where ejecucion_id=?", obligacion))
          .hasSize(fallosPrevios + 1);
      assertThat(cargas).as("entidades de intentos leídas durante la recuperación").isZero();
    }
  }

  private MedidorSql.Medicion<?> medirEdicionConDonantes(int cantidad) {
    long u = usuario();
    var sobres = sobres(u, 24, 0);
    long destino = sobres.getFirst();
    var origenes = sobres.subList(1, 13);
    for (long origen : origenes) movimiento(u, origen, "INGRESO", 20, HOY);
    var coberturas = origenes.subList(0, cantidad).stream()
        .map(id -> new CoberturaMovimientoRequest(id, importe(12 / cantidad))).toList();
    var anterior = movimientos.crearMovimiento(u, gasto(12, HOY, destino, coberturas));
    var antes = estado(u);
    var saldosAntes = presupuesto.consultarSaldos(u);
    assertThat(antes.presupuestos()).hasSize(2 * cantidad)
        .allSatisfy(fila -> assertThat(fila).containsEntry("movimiento_id", anterior.id()));

    var m = MedidorSql.medir(() -> movimientos.actualizarMovimiento(u, anterior.id(),
        new MovimientoRequest("Gasto M6 editado", importe(12), GASTO, HOY, destino, null)));
    imprimir("edición de concepto con " + cantidad + " donantes y 24 sobres", m);
    assertThat(m.resultado().id()).isEqualTo(anterior.id());
    assertThat(m.resultado().concepto()).isEqualTo("Gasto M6 editado");
    assertThat(m.contar(ESCRITURA)).isOne();
    assertThat(m.contar(SECUENCIA)).isZero();
    assertThat(estado(u).presupuestos()).isEqualTo(antes.presupuestos());
    assertThat(presupuesto.consultarSaldos(u)).isEqualTo(saldosAntes);
    return m;
  }

  private void comprobarCicloMasivo(boolean gasto) {
    long u = usuario();
    LocalDate alta = HOY.withDayOfMonth(1);
    LocalDate futura = alta.plusMonths(1);
    String tabla = gasto ? "gastos_recurrentes" : "ingresos_recurrentes";
    if (gasto) {
      long s = sobres(u, 1, 0).getFirst();
      crearGastoRecurrente(u, s, alta);
      assertThat(jdbc.update("""
          insert into gastos_recurrentes(usuario_id,sobre_id,nombre,importe,dia_mes,fecha_alta_negocio)
          select ?,?,'Gasto futuro',1,1,? from generate_series(1,65533)
          """, u, s, futura)).isEqualTo(65_533);
    } else {
      crearIngresoRecurrente(u, alta);
      assertThat(jdbc.update("""
          insert into ingresos_recurrentes(usuario_id,nombre,importe,dia_mes,fecha_alta_negocio)
          select ?,'Ingreso futuro',1,1,? from generate_series(1,65533)
          """, u, futura)).isEqualTo(65_533);
    }
    assertThat(jdbc.queryForObject("select count(*) from " + tabla + " where usuario_id=? and activo",
        Long.class, u)).isEqualTo(65_534);

    var m = MedidorSql.medir(() -> gasto
        ? generarGasto.generarObligaciones(u, HOY) : generarIngreso.generarObligaciones(u, HOY));
    imprimir("generación " + tabla + " con 65534 configuraciones", m);
    assertThat(m.resultado()).isOne();
    assertThat(m.contar(LECTURA)).isEqualTo(3);
    assertThat(m.contar(ESCRITURA)).isOne();
    assertThat(m.sentencias().stream()
        .filter(s -> s.tipo() == LECTURA && s.sql().contains(tabla + "_ejecuciones")).toList())
        .singleElement().satisfies(s -> {
          assertThat(s.sql()).contains("usuario_id", "activo", "periodo");
          assertThat(s.sql().chars().filter(c -> c == '?').count()).isEqualTo(3);
        });
    assertThat(filas("select * from movimientos where usuario_id=?", u)).isEmpty();
  }

  private MedidorSql.Medicion<?> medirCobertura(int cantidad) {
    long u = usuario();
    var sobres = sobres(u, cantidad, 0);
    long destino = sobres.getFirst();
    movimiento(u, null, "INGRESO", 5, HOY);
    var donantes = sobres.subList(1, 4);
    for (long donante : donantes) movimiento(u, donante, "INGRESO", 20, HOY);
    var coberturas = donantes.stream().map(d -> new CoberturaMovimientoRequest(d, importe(4))).toList();
    var medicion = MedidorSql.medir(() -> movimientos.crearMovimiento(u, gasto(17, HOY, destino, coberturas)));
    imprimir("cobertura 3 donantes de " + cantidad, medicion);
    System.out.println("M6 cobertura lecturas de preparación=" + financierasAntesDelPrimerApunte(medicion)
        + " financieras totales=" + medicion.consultasFinancieras());
    assertThat(medicion.resultado().importe()).isEqualByComparingTo("17");
    assertThat(presupuesto.consultarSaldoSobre(u, destino)).isZero();
    for (long donante : donantes) assertThat(presupuesto.consultarSaldoSobre(u, donante)).isEqualByComparingTo("16");
    assertThat(presupuesto.consultarSaldoSinAsignar(u)).isZero();
    assertThat(filas("select * from movimientos_presupuesto where usuario_id=? order by id", u))
        .hasSize(7).allSatisfy(f -> assertThat(f).containsEntry("movimiento_id", medicion.resultado().id()));
    return medicion;
  }

  private static long financierasAntesDelPrimerApunte(MedidorSql.Medicion<?> medicion) {
    return medicion.sentencias().stream().takeWhile(s -> s.tipo() != ESCRITURA)
        .filter(MedidorSql.Sentencia::consultaFinanciera).count();
  }

  private <T> List<T> competirBajoC2(long usuario, Callable<T> operacion) throws Exception {
    var tx = new TransactionTemplate(gestor);
    try (var hilos = Executors.newFixedThreadPool(2)) {
      var futuros = tx.execute(status -> {
        bloqueo.bloquear(usuario).orElseThrow();
        int titular = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        Callable<T> competidor = () -> {
          try (var tiempo = reloj.fijar(INSTANTE)) {
            return operacion.call();
          }
        };
        var primera = hilos.submit(competidor);
        var segunda = hilos.submit(competidor);
        long limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        long esperando = 0;
        while (System.nanoTime() < limite) {
          esperando = jdbc.queryForObject("""
              select count(*) from pg_stat_activity where ? = any(pg_blocking_pids(pid))
              """, Long.class, titular);
          if (esperando > 0 && !primera.isDone() && !segunda.isDone()) break;
          if (primera.isDone() || segunda.isDone()) break;
          LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        }
        assertThat(esperando).as("competidores esperando el bloqueo real en PostgreSQL").isPositive();
        assertThat(primera.isDone() || segunda.isDone()).isFalse();
        return List.of(primera, segunda);
      });
      return List.of(futuros.get(0).get(20, TimeUnit.SECONDS), futuros.get(1).get(20, TimeUnit.SECONDS));
    }
  }

  private long usuario() {
    return jdbc.queryForObject("""
        insert into usuarios(nombre,email,contrasena) values ('M6',?,'dato-sintetico') returning id
        """, Long.class, UUID.randomUUID() + "@example.test");
  }

  private List<Long> sobres(long usuario, int cantidad, int mensual) {
    return jdbc.queryForList("""
        insert into sobres(usuario_id,nombre,descripcion,icono,color,presupuesto_mensual)
        select ?, 'Sobre M6', 'Descripción M6', 'icono', '#123456', ? from generate_series(1,?) returning id
        """, Long.class, usuario, mensual, cantidad).stream().sorted().toList();
  }

  private long movimiento(long usuario, Long sobre, String tipo, int cantidad, LocalDate fecha) {
    return jdbc.queryForObject("""
        insert into movimientos(usuario_id,sobre_id,tipo,importe,concepto,fecha)
        values (?,?,?,?,'Dato M6',?) returning id
        """, Long.class, usuario, sobre, tipo, cantidad, fecha);
  }

  private void partida(long usuario, long sobre, Long movimiento, String tipo, int cantidad, LocalDate fecha) {
    jdbc.update("""
        insert into movimientos_presupuesto(operacion_id,usuario_id,sobre_id,movimiento_id,tipo,importe,fecha)
        values (nextval('operacion_presupuesto_seq'),?,?,?,?,?,?)
        """, usuario, sobre, movimiento, tipo, cantidad, fecha);
  }

  private long crearGastoRecurrente(long usuario, long sobre, LocalDate alta) {
    return jdbc.queryForObject("""
        insert into gastos_recurrentes(usuario_id,sobre_id,nombre,importe,dia_mes,fecha_alta_negocio)
        values (?,?,'Gasto sintético',10,31,?) returning id
        """, Long.class, usuario, sobre, alta);
  }

  private long crearIngresoRecurrente(long usuario, LocalDate alta) {
    return jdbc.queryForObject("""
        insert into ingresos_recurrentes(usuario_id,nombre,importe,dia_mes,fecha_alta_negocio)
        values (?,'Ingreso sintético',10,1,?) returning id
        """, Long.class, usuario, alta);
  }

  private long prepararObligacionGasto(long usuario) {
    long s = sobres(usuario, 1, 0).getFirst();
    movimiento(usuario, s, "INGRESO", 20, FEBRERO);
    long gasto = crearGastoRecurrente(usuario, s, HOY.withDayOfMonth(1));
    assertThat(generarGasto.generarObligaciones(usuario, HOY)).isOne();
    return jdbc.queryForObject("select id from gastos_recurrentes_ejecuciones where gasto_recurrente_id=?", Long.class, gasto);
  }

  private List<Long> intentos(long obligacion, int cantidad) {
    return jdbc.queryForList("""
        insert into gastos_recurrentes_ejecuciones_intentos(ejecucion_id,fecha_intento,resultado,error)
        select ?,?::timestamptz,'FALLIDO','M6 marcador arbitrario' from generate_series(1,?) returning id
        """, Long.class, obligacion, INSTANTE.toString(), cantidad).stream().sorted().toList();
  }

  private Estado estado(long usuario) {
    return new Estado(filas("select * from sobres where usuario_id=? order by id", usuario),
        filas("select * from movimientos where usuario_id=? order by id", usuario),
        filas("select * from movimientos_presupuesto where usuario_id=? order by id", usuario));
  }

  private record Estado(List<Map<String, Object>> sobres, List<Map<String, Object>> financieros,
      List<Map<String, Object>> presupuestos) {}

  private List<Map<String, Object>> filas(String sql, Object... parametros) {
    return jdbc.queryForList(sql, parametros);
  }

  private static SaldoSobreResponse filaResumen(long id, int gasto, int saldo, int consumo, int referencia) {
    return new SaldoSobreResponse(id, "Sobre M6", "Descripción M6", "icono", "#123456", importe(0),
        importe(gasto), importe(saldo), importe(consumo), importe(referencia));
  }

  private static List<BigDecimal> totales(ResumenPresupuestoResponse dto) {
    return List.of(dto.saldoTotal().setScale(2), dto.saldoSinAsignar().setScale(2), dto.sobres().getFirst().saldo().setScale(2));
  }

  private static BigDecimal importe(int cantidad) {
    return BigDecimal.valueOf(cantidad).setScale(2);
  }

  private static MovimientoRequest gasto(int cantidad, LocalDate fecha, long sobre,
      List<CoberturaMovimientoRequest> coberturas) {
    return new MovimientoRequest("Gasto M6", importe(cantidad), GASTO, fecha, sobre, coberturas);
  }

  private static List<CoberturaMovimientoRequest> cobertura(long sobre, int cantidad) {
    return List.of(new CoberturaMovimientoRequest(sobre, importe(cantidad)));
  }

  private static void imprimir(String caso, MedidorSql.Medicion<?> medicion) {
    System.out.println("M6 " + caso + " " + medicion.totales());
  }

  private static void esperar(CountDownLatch barrera) {
    try {
      assertThat(barrera.await(15, TimeUnit.SECONDS)).as("barrera entre la lectura y el commit").isTrue();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new AssertionError(e);
    }
  }

  private static <T> T ejecutar(Callable<T> operacion) {
    try {
      return operacion.call();
    } catch (Exception e) {
      throw new AssertionError(e);
    }
  }
}

@SpringBootTest(properties = "spring.flyway.target=17")
@IsolatedPostgres
@Import({MedidorSql.Configuracion.class, RelojPruebas.Configuracion.class})
class RendimientoConsultasV17Tests {

  @Autowired private ApplicationContext contexto;
  private RendimientoConsultasTests escenario;

  @BeforeEach
  void prepararEscenarioHistorico() {
    escenario = new RendimientoConsultasTests();
    contexto.getAutowireCapableBeanFactory().autowireBean(escenario);
  }

  @Test
  void saldosSinSobresConservanElTotalYExcluyenPartidasDeSobresAjenos() {
    escenario.saldosSinSobresConservanElTotalYExcluyenPartidasDeSobresAjenos();
  }

  @ParameterizedTest
  @ValueSource(ints = {12, 120})
  void historialYNotificacionesConservanConsultasOrdenTitularidadYMensajes(int cantidad) {
    escenario.historialYNotificacionesConservanConsultasOrdenTitularidadYMensajes(cantidad);
  }
}
