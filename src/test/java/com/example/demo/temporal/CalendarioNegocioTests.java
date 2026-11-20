package com.example.demo.temporal;

import static com.example.demo.movimiento.TipoMovimiento.GASTO;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.demo.CicloRecurrenteUsuario;
import com.example.demo.recurrente.CorteRecurrente;
import com.example.demo.EjecucionRecurrentesOrquestador;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionIntentoService;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionService;
import com.example.demo.movimiento.MovimientoService;
import com.example.demo.movimiento.dto.MovimientoRequest;
import com.example.demo.presupuesto.AsignacionMensualService;
import com.example.demo.presupuesto.MovimientoPresupuestoService;
import com.example.demo.presupuesto.ResumenPresupuestoService;
import com.example.demo.presupuesto.dto.AsignarPresupuestoRequest;
import com.example.demo.presupuesto.dto.RetirarPresupuestoRequest;
import com.example.demo.presupuesto.dto.TransferirPresupuestoRequest;
import com.example.demo.seguridad.JwtService;
import com.example.demo.sobre.SobreService;
import com.example.demo.sobre.dto.CrearSobreRequest;
import com.example.demo.support.EjecutorConcurrente;
import com.example.demo.support.IsolatedPostgres;
import com.example.demo.support.RelojPruebas;
import com.example.demo.usuario.BloqueoFinancieroUsuario;
import com.example.demo.usuario.UsuarioRepository;
import com.example.demo.usuario.UsuarioService;
import com.example.demo.usuario.dto.RegistroUsuarioRequest;

@SpringBootTest(properties = "spring.datasource.hikari.connection-init-sql=SET statement_timeout = '30s'")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@IsolatedPostgres
@Import(RelojPruebas.Configuracion.class)
class CalendarioNegocioTests {
  private static final LocalDate DICIEMBRE = LocalDate.of(2026, 12, 1);
  private static final LocalDate ENERO = LocalDate.of(2027, 1, 1);
  private static final LocalDate VISPERA = ENERO.minusDays(1);
  private static final Instant ANTES = Instant.parse("2026-12-31T22:59:55Z");
  private static final Instant DESPUES = Instant.parse("2026-12-31T23:00:05Z");
  private static final Instant ENERO_EN_AMBAS_ZONAS = Instant.parse("2027-01-01T00:00:05Z");
  private static final int LIMITE = 10;

  @Autowired private JdbcClient jdbc;
  @Autowired private RelojPruebas reloj;
  @Autowired private UsuarioService usuarios;
  @Autowired private UsuarioRepository usuarioRepository;
  @Autowired private JwtService jwt;
  @Autowired private MockMvc mvc;
  @MockitoSpyBean private AsignacionMensualService asignaciones;
  @Autowired private ResumenPresupuestoService resumen;
  @Autowired private SobreService sobres;
  @Autowired private MovimientoService movimientos;
  @Autowired private CicloRecurrenteUsuario ciclo;
  @Autowired private BloqueoFinancieroUsuario bloqueo;
  @Autowired private PlatformTransactionManager transacciones;
  @MockitoSpyBean private IngresoRecurrenteEjecucionService ingresos;
  @MockitoSpyBean private IngresoRecurrenteEjecucionIntentoService intentoIngreso;
  @MockitoSpyBean private MovimientoPresupuestoService presupuesto;

  private final AtomicReference<Instant> instante = new AtomicReference<>();

  @BeforeEach
  void inicio() {
    // Los espías dan a esta clase un contexto propio. El disparador global parte de una base vacía.
    jdbc.sql("TRUNCATE TABLE usuarios RESTART IDENTITY CASCADE").update();
    instante.set(ANTES);
  }

  @Test
  void asignaAlAbrirEneroEnMadridYNoReabreDiciembre() throws Exception {
    long usuario = usuario();
    long sobre = sobre(usuario, 50);
    apunte(usuario, null, "INGRESO", 80, VISPERA);
    instante.set(DESPUES);
    enFecha(() -> {
      asignaciones.procesarAsignacionesMensuales(usuario);
      asignaciones.procesarAsignacionesMensuales(usuario);
      return null;
    });

    assertThat(presupuesto.consultarSaldoSobre(usuario, sobre)).isEqualByComparingTo("50");
    assertThat(presupuesto.consultarSaldoSinAsignar(usuario)).isEqualByComparingTo("30");
    assertThat(fechasPresupuesto(usuario)).containsExactly(ENERO);
    assertThat(periodo(sobre)).isEqualTo("2027-01");
  }

  @Test
  void elResumenUsaElMesDeMadridInclusoSiLaJvmSigueEnDiciembre() throws Exception {
    long usuario = usuario();
    long sobre = sobre(usuario, 50);
    apunte(usuario, sobre, "INGRESO", 50, VISPERA);
    apunte(usuario, sobre, "GASTO", 12, VISPERA);
    apunte(usuario, sobre, "GASTO", 6, ENERO);
    instante.set(DESPUES);
    var dto = enFecha(() -> resumen.consultarResumen(usuario));

    assertThat(dto.saldoTotal()).isEqualByComparingTo("32");
    assertThat(dto.sobres()).singleElement().satisfies(saldo -> assertAll(
        () -> assertThat(saldo.gastadoMes()).isEqualByComparingTo("6"),
        () -> assertThat(saldo.consumidoMes()).isEqualByComparingTo("6")));
  }

  @Test
  void capturaElDiaDespuesDeEsperarElBloqueoFinanciero() throws Exception {
    long usuario = usuario();
    long sobre = sobre(usuario, 30);
    apunte(usuario, null, "INGRESO", 50, VISPERA);
    var pidBloqueante = new CompletableFuture<Integer>();
    var liberar = new CountDownLatch(1);
    try (var hilos = new EjecutorConcurrente()) {
      var primero = hilos.submit(() -> new TransactionTemplate(transacciones).execute(tx -> {
        bloqueo.bloquear(usuario).orElseThrow();
        pidBloqueante.complete(jdbc.sql("SELECT pg_backend_pid()").query(Integer.class).single());
        esperar(liberar);
        return true;
      }));
      try {
        int pid = pidBloqueante.get(LIMITE, SECONDS);
        var segundo = hilos.submit(() -> enFecha(() -> {
          asignaciones.procesarAsignacionesMensuales(usuario);
          return true;
        }));
        await().pollInSameThread().atMost(Duration.ofSeconds(LIMITE)).until(() -> jdbc.sql("""
            SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname = current_database()
                AND :pid = ANY(pg_blocking_pids(pid)))
            """).param("pid", pid).query(Boolean.class).single());
        assertThat(segundo.isDone()).isFalse();
        assertThat(fechasPresupuesto(usuario)).isEmpty();
        instante.set(DESPUES);
        liberar.countDown();
        assertThat(segundo.get(LIMITE, SECONDS)).isTrue();
      } finally {
        liberar.countDown();
      }
      assertThat(primero.get(LIMITE, SECONDS)).isTrue();
    }
    assertThat(presupuesto.consultarSaldoSinAsignar(usuario)).isEqualByComparingTo("20");
    assertThat(fechasPresupuesto(usuario)).containsExactly(ENERO);
    assertThat(periodo(sobre)).isEqualTo("2027-01");
  }

  @Test
  void repiteDesdeIngresosSiCambiaElDiaEntreFases() throws Exception {
    var datos = recurrentes();
    doAnswer(invocacion -> {
      Object ejecutados = invocacion.callRealMethod();
      instante.set(DESPUES);
      return ejecutados;
    }).when(ingresos).procesarPendientesDelCiclo(datos.usuario(), new CorteRecurrente(VISPERA));

    assertThat(enFecha(() -> ciclo.procesar(datos.usuario()))).isTrue();
    comprobarCicloDeEnero(datos);
    assertThat(enFecha(() -> ciclo.procesar(datos.usuario()))).isTrue();
    comprobarCicloDeEnero(datos);
  }

  @Test
  void reevaluaElCorteDespuesDeEsperarElTurnoA5() throws Exception {
    var datos = recurrentes();
    var dentro = new CountDownLatch(1);
    var salir = new CountDownLatch(1);
    var hiloSegundo = new CompletableFuture<Thread>();
    var primero = new AtomicBoolean(true);
    doAnswer(invocacion -> {
      if (primero.getAndSet(false)) {
        dentro.countDown();
        esperar(salir);
        throw new IllegalStateException("Fallo sintético del primer turno M5");
      }
      return invocacion.callRealMethod();
    }).when(ingresos).procesarPendientesDelCiclo(datos.usuario(), new CorteRecurrente(VISPERA));

    try (var hilos = new EjecutorConcurrente()) {
      var anterior = hilos.submit(() -> {
        assertThatThrownBy(() -> enFecha(() -> ciclo.procesar(datos.usuario())))
            .hasMessage("Fallo sintético del primer turno M5");
        return true;
      });
      try {
        esperar(dentro);
        var siguiente = hilos.submit(() -> {
          hiloSegundo.complete(Thread.currentThread());
          return enFecha(() -> ciclo.procesar(datos.usuario()));
        });
        Thread hilo = hiloSegundo.get(LIMITE, SECONDS);
        await().pollInSameThread().atMost(Duration.ofSeconds(LIMITE)).until(() ->
            hilo.getState() == Thread.State.WAITING && java.util.Arrays.stream(hilo.getStackTrace())
                .anyMatch(m -> m.getClassName().equals(CicloRecurrenteUsuario.class.getName())));
        instante.set(DESPUES);
        salir.countDown();
        assertThat(siguiente.get(LIMITE, SECONDS)).isTrue();
      } finally {
        salir.countDown();
      }
      assertThat(anterior.get(LIMITE, SECONDS)).isTrue();
    }
    comprobarCicloDeEnero(datos);
  }

  @Test
  void unSegundoCambioAplazaAlUsuarioSinFrenarALosDemas() throws Exception {
    var afectado = recurrentes();
    var siguiente = recurrentes();
    LocalDate nuevoDia = ENERO.plusDays(1);
    doAnswer(invocacion -> {
      Object ejecutados = invocacion.callRealMethod();
      instante.set(DESPUES);
      return ejecutados;
    }).when(ingresos).procesarPendientesDelCiclo(afectado.usuario(), new CorteRecurrente(VISPERA));
    doAnswer(invocacion -> {
      Object ejecutados = invocacion.callRealMethod();
      instante.set(Instant.parse("2027-01-01T23:00:05Z"));
      return ejecutados;
    }).when(ingresos).procesarPendientesDelCiclo(afectado.usuario(), new CorteRecurrente(ENERO));

    var orquestador = new EjecucionRecurrentesOrquestador(ciclo, usuarioRepository);
    enFecha(() -> {
      orquestador.procesarObligacionesDiarias();
      return null;
    });
    assertAll(
        () -> assertThat(tiposYFechas(afectado.usuario())).containsExactly(
            new Cargo("INGRESO", DICIEMBRE), new Cargo("INGRESO", ENERO)),
        () -> assertThat(fechasPresupuesto(afectado.usuario())).isEmpty(),
        () -> assertThat(tiposYFechas(siguiente.usuario())).containsExactly(
            new Cargo("INGRESO", DICIEMBRE), new Cargo("INGRESO", ENERO), new Cargo("GASTO", ENERO)),
        () -> assertThat(fechasPresupuesto(siguiente.usuario())).containsExactly(nuevoDia));
  }

  @Test
  void unCorteQueCaducaMientrasLaFaseEsperaC2ReiniciaSinRegistrarUnFallo() throws Exception {
    var datos = recurrentes();
    var faseSolicitada = new CountDownLatch(1);
    var continuarFase = new CountDownLatch(1);
    var liberarC2 = new CountDownLatch(1);
    var pidBloqueante = new CompletableFuture<Integer>();
    doAnswer(invocacion -> {
      faseSolicitada.countDown();
      esperar(continuarFase);
      return invocacion.callRealMethod();
    }).when(asignaciones).procesarAsignacionesDelCiclo(datos.usuario(), new CorteRecurrente(VISPERA));

    try (var hilos = new EjecutorConcurrente()) {
      var enCurso = hilos.submit(() -> enFecha(() -> ciclo.procesar(datos.usuario())));
      try {
        esperar(faseSolicitada);
        var dueno = hilos.submit(() -> new TransactionTemplate(transacciones).execute(tx -> {
          bloqueo.bloquear(datos.usuario()).orElseThrow();
          pidBloqueante.complete(jdbc.sql("SELECT pg_backend_pid()").query(Integer.class).single());
          esperar(liberarC2);
          return true;
        }));
        int pid = pidBloqueante.get(LIMITE, SECONDS);
        continuarFase.countDown();
        await().pollInSameThread().atMost(Duration.ofSeconds(LIMITE)).until(() -> jdbc.sql("""
            SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database()
                AND :pid=ANY(pg_blocking_pids(pid)))
            """).param("pid", pid).query(Boolean.class).single());
        assertThat(fechasPresupuesto(datos.usuario())).isEmpty();
        instante.set(DESPUES);
        liberarC2.countDown();
        assertThat(dueno.get(LIMITE, SECONDS)).isTrue();
        assertThat(enCurso.get(LIMITE, SECONDS)).isTrue();
      } finally {
        continuarFase.countDown();
        liberarC2.countDown();
      }
    }
    comprobarCicloDeEnero(datos);
    assertThat(jdbc.sql("SELECT count(*) FROM notificaciones WHERE usuario_id=:id")
        .param("id", datos.usuario()).query(Long.class).single()).isZero();
  }

  @Test
  void unRetrocesoAplazaLasFasesPendientesSinReabrirElPeriodoAnterior() throws Exception {
    var datos = recurrentes();
    instante.set(DESPUES);
    doAnswer(invocacion -> {
      Object ejecutados = invocacion.callRealMethod();
      instante.set(ANTES);
      return ejecutados;
    }).when(ingresos).procesarPendientesDelCiclo(datos.usuario(), new CorteRecurrente(ENERO));

    assertThat(enFecha(() -> ciclo.procesar(datos.usuario()))).isTrue();
    assertThat(tiposYFechas(datos.usuario())).containsExactly(
        new Cargo("INGRESO", DICIEMBRE), new Cargo("INGRESO", ENERO));
    assertThat(fechasPresupuesto(datos.usuario())).isEmpty();
    assertThat(jdbc.sql("SELECT count(*) FROM notificaciones WHERE usuario_id=:id")
        .param("id", datos.usuario()).query(Long.class).single()).isZero();
  }

  @Test
  void unAltaDeSobreYaIniciadaConservaSuFechaAlCruzarMedianoche() throws Exception {
    long usuario = usuario();
    ingresoRecurrente(usuario, ENERO.plusMonths(1));
    apunte(usuario, null, "INGRESO", 50, VISPERA);
    doAnswer(invocacion -> {
      Object respuesta = invocacion.callRealMethod();
      instante.set(ENERO_EN_AMBAS_ZONAS);
      return respuesta;
    }).when(presupuesto).asignar(org.mockito.ArgumentMatchers.eq(usuario),
        org.mockito.ArgumentMatchers.any(AsignarPresupuestoRequest.class),
        org.mockito.ArgumentMatchers.eq(VISPERA));

    long id = enFecha(() -> sobres.crearSobre(usuario,
        new CrearSobreRequest("Sobre de alta M5", null, null, null, euros(10), euros(30), 1))).id();

    assertAll(
        () -> assertThat(fechasPresupuesto(usuario)).containsExactly(VISPERA, VISPERA),
        () -> assertThat(periodo(id)).isEqualTo("2026-12"),
        () -> assertThat(presupuesto.consultarSaldoSobre(usuario, id)).isEqualByComparingTo("30"),
        () -> assertThat(presupuesto.consultarSaldoSinAsignar(usuario)).isEqualByComparingTo("20"));
  }

  @Test
  void elAltaInmediataConservaLaFechaProgramadaYRecalculaEnElMesVigente() throws Exception {
    var titular = titular();
    long sobre = sobre(titular.id(), 30);
    doAnswer(invocacion -> {
      instante.set(DESPUES);
      return invocacion.callRealMethod();
    }).when(ingresos).procesarEjecucionInicial(org.mockito.ArgumentMatchers.anyLong(),
        org.mockito.ArgumentMatchers.eq(VISPERA));

    enFecha(() -> mvc.perform(post("/api/ingresos-recurrentes").header("Authorization", "Bearer " + jwt.generarToken(titular.id(), titular.email()))
        .contentType(MediaType.APPLICATION_JSON).content("""
            {"nombre":"Alta al cierre M5","importe":100}
            """)).andExpect(status().isCreated()));

    var fecha = jdbc.sql("""
        SELECT e.fecha_programada FROM ingresos_recurrentes_ejecuciones e
        JOIN ingresos_recurrentes r ON r.id=e.ingreso_recurrente_id WHERE r.usuario_id=:u
        """).param("u", titular.id()).query(LocalDate.class).single();
    assertThat(fecha).isEqualTo(VISPERA);
    assertThat(jdbc.sql("SELECT fecha_alta_negocio FROM ingresos_recurrentes WHERE usuario_id=:u")
        .param("u", titular.id()).query(LocalDate.class).single()).isEqualTo(fecha);
    assertThat(tiposYFechas(titular.id())).containsExactly(new Cargo("INGRESO", VISPERA));
    assertThat(presupuesto.consultarSaldoSobre(titular.id(), sobre)).isEqualByComparingTo("30");
    assertThat(fechasPresupuesto(titular.id())).containsExactly(ENERO);
  }

  @Test
  void elAltaSigueRespondiendo201SiElAbonoFallaDespuesDeMedianoche() throws Exception {
    var titular = titular();
    sobre(titular.id(), 30);
    doAnswer(invocacion -> {
      instante.set(DESPUES);
      throw new IllegalStateException("Fallo sintético del abono inicial M5");
    }).when(intentoIngreso).intentarEjecutar(org.mockito.ArgumentMatchers.anyLong(),
        org.mockito.ArgumentMatchers.eq(VISPERA));

    enFecha(() -> mvc.perform(post("/api/ingresos-recurrentes")
        .header("Authorization", "Bearer " + jwt.generarToken(titular.id(), titular.email()))
        .contentType(MediaType.APPLICATION_JSON).content("""
            {"nombre":"Alta con fallo M5","importe":100}
            """)).andExpect(status().isCreated()));

    var obligaciones = jdbc.sql("""
        SELECT e.fecha_programada, e.estado, e.numero_intentos
        FROM ingresos_recurrentes_ejecuciones e JOIN ingresos_recurrentes r ON r.id=e.ingreso_recurrente_id
        WHERE r.usuario_id=:u
        """).param("u", titular.id()).query(ObligacionIngreso.class).list();
    assertAll(
        () -> assertThat(obligaciones).containsExactly(new ObligacionIngreso(VISPERA, "PENDIENTE", 1)),
        () -> assertThat(tiposYFechas(titular.id())).isEmpty(),
        () -> assertThat(fechasPresupuesto(titular.id())).isEmpty(),
        () -> assertThat(jdbc.sql("SELECT count(*) FROM notificaciones WHERE usuario_id=:u")
            .param("u", titular.id()).query(Long.class).single()).isOne());
  }

  @Test
  void lasPartidasGeneradasUsanMadridYLaEdicionRespetaLaFechaElegida() throws Exception {
    long usuario = usuario();
    long origen = sobre(usuario, 0);
    long destino = sobre(usuario, 0);
    apunte(usuario, origen, "INGRESO", 100, VISPERA);
    apunte(usuario, null, "INGRESO", 50, VISPERA);
    instante.set(DESPUES);
    LocalDate elegida = VISPERA.minusDays(1);
    long gasto = enFecha(() -> {
      presupuesto.transferir(usuario, new TransferirPresupuestoRequest(origen, destino, euros(20), "Transferencia M5"));
      presupuesto.retirar(usuario, new RetirarPresupuestoRequest(origen, euros(5), "Retirada M5"));
      long id = movimientos.crearMovimiento(usuario,
          new MovimientoRequest("Gasto con cobertura", euros(30), GASTO, VISPERA, destino, List.of())).id();
      movimientos.actualizarMovimiento(usuario, id,
          new MovimientoRequest("Gasto corregido", euros(40), GASTO, elegida, destino, List.of()));
      apunte(usuario, destino, "INGRESO", 10, elegida);
      sobres.desactivarSobre(usuario, destino);
      return id;
    });

    assertThat(jdbc.sql("SELECT fecha FROM movimientos WHERE id=:id")
        .param("id", gasto).query(LocalDate.class).single()).isEqualTo(elegida);
    assertAll(
        () -> assertThat(fechasPresupuesto(usuario)).hasSize(7).containsOnly(ENERO),
        () -> assertThat(presupuesto.consultarSaldoSobre(usuario, origen)).isEqualByComparingTo("75"),
        () -> assertThat(presupuesto.consultarSaldoSobre(usuario, destino)).isEqualByComparingTo("0"),
        () -> assertThat(presupuesto.consultarSaldoSinAsignar(usuario)).isEqualByComparingTo("45"));
  }

  private void comprobarCicloDeEnero(Ciclo datos) {
    assertAll(
        () -> assertThat(tiposYFechas(datos.usuario())).containsExactly(
            new Cargo("INGRESO", DICIEMBRE), new Cargo("INGRESO", ENERO), new Cargo("GASTO", ENERO)),
        () -> assertThat(jdbc.sql("""
            SELECT 'INGRESO' AS tipo,e.fecha_programada AS fecha FROM ingresos_recurrentes_ejecuciones e
            JOIN ingresos_recurrentes i ON i.id=e.ingreso_recurrente_id WHERE i.usuario_id=:u AND e.estado='EJECUTADO'
            UNION ALL
            SELECT 'GASTO',e.fecha_programada FROM gastos_recurrentes_ejecuciones e
            JOIN gastos_recurrentes g ON g.id=e.gasto_recurrente_id WHERE g.usuario_id=:u AND e.estado='EJECUTADO'
            """).param("u", datos.usuario()).query(Cargo.class).list()).containsExactlyInAnyOrder(
                new Cargo("INGRESO", DICIEMBRE), new Cargo("INGRESO", ENERO), new Cargo("GASTO", ENERO)),
        () -> assertThat(fechasPresupuesto(datos.usuario())).containsExactly(ENERO),
        () -> assertThat(periodo(datos.sobre())).isEqualTo("2027-01"),
        () -> assertThat(presupuesto.consultarSaldoSobre(datos.usuario(), datos.sobre())).isEqualByComparingTo("20"),
        () -> assertThat(presupuesto.consultarSaldoSinAsignar(datos.usuario())).isEqualByComparingTo("170"));
  }

  private Ciclo recurrentes() {
    long id = usuario();
    long sobre = sobre(id, 30);
    ingresoRecurrente(id, DICIEMBRE);
    jdbc.sql("""
        INSERT INTO gastos_recurrentes (usuario_id,sobre_id,nombre,importe,dia_mes,activo,fecha_creacion,fecha_alta_negocio)
        VALUES (:u,:s,'Gasto periódico M5',10,1,true,CAST(:fecha AS timestamp) AT TIME ZONE 'Europe/Madrid',CAST(:fecha AS date))
        """).param("u",id).param("s",sobre).param("fecha",VISPERA.atStartOfDay()).update();
    return new Ciclo(id, sobre);
  }

  private void ingresoRecurrente(long usuario, LocalDate alta) {
    jdbc.sql("""
        INSERT INTO ingresos_recurrentes (usuario_id,nombre,importe,dia_mes,activo,fecha_creacion,fecha_alta_negocio)
        VALUES (:u,'Ingreso periódico M5',100,1,true,CAST(:fecha AS timestamp) AT TIME ZONE 'Europe/Madrid',CAST(:fecha AS date))
        """).param("u",usuario).param("fecha",alta.atStartOfDay()).update();
  }

  private long usuario() {
    return titular().id();
  }

  private Titular titular() {
    String email = "m5-" + UUID.randomUUID() + "@example.test";
    long id = usuarios.registrarUsuario(new RegistroUsuarioRequest("Titular M5", email, "fixture-sintetico-M5")).id();
    return new Titular(id, email);
  }

  private long sobre(long usuario, int mensual) {
    return jdbc.sql("""
        INSERT INTO sobres (usuario_id,nombre,presupuesto_mensual,prioridad,activo,fecha_creacion)
        VALUES (:u,'Sobre M5',:mensual,1,true,:fecha) RETURNING id
        """).param("u",usuario).param("mensual",mensual).param("fecha",DICIEMBRE.atStartOfDay()).query(Long.class).single();
  }

  private void apunte(long usuario, Long sobre, String tipo, int importe, LocalDate fecha) {
    jdbc.sql("""
        INSERT INTO movimientos (usuario_id,sobre_id,tipo,concepto,importe,fecha)
        VALUES (:u,:s,:tipo,'Apunte de prueba M5',:importe,:fecha)
        """).param("u",usuario).param("s",sobre).param("tipo",tipo).param("importe",importe).param("fecha",fecha).update();
  }

  private List<LocalDate> fechasPresupuesto(long usuario) {
    return jdbc.sql("SELECT fecha FROM movimientos_presupuesto WHERE usuario_id=:u ORDER BY id")
        .param("u",usuario).query(LocalDate.class).list();
  }

  private List<Cargo> tiposYFechas(long usuario) {
    return jdbc.sql("SELECT tipo,fecha FROM movimientos WHERE usuario_id=:u ORDER BY id")
        .param("u",usuario).query(Cargo.class).list();
  }

  private String periodo(long sobre) {
    return jdbc.sql("SELECT periodo_asignacion FROM sobres WHERE id=:id").param("id",sobre).query(String.class).single();
  }

  private <T> T enFecha(Callable<T> operacion) throws Exception {
    try (var alcance = reloj.usar(instante::get)) {
      return operacion.call();
    }
  }

  private static void esperar(CountDownLatch puerta) {
    try {
      assertThat(puerta.await(2L * LIMITE, SECONDS)).isTrue();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new AssertionError(e);
    }
  }

  private static BigDecimal euros(int importe) {
    return BigDecimal.valueOf(importe);
  }

  private record Ciclo(long usuario, long sobre) {}
  private record Cargo(String tipo, LocalDate fecha) {}
  private record ObligacionIngreso(LocalDate fechaProgramada, String estado, int numeroIntentos) {}
  private record Titular(long id, String email) {}

}
