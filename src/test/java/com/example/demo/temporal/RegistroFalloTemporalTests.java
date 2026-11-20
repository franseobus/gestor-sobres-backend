package com.example.demo.temporal;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.demo.gasto.GastoRecurrenteEjecucion;
import com.example.demo.gasto.GastoRecurrenteEjecucionIntentoService;
import com.example.demo.gasto.GastoRecurrenteEjecucionService;
import com.example.demo.ingreso.IngresoRecurrenteEjecucion;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionIntentoService;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionService;
import com.example.demo.movimiento.MovimientoService;
import com.example.demo.recurrente.MotivoFalloRecurrente;
import com.example.demo.support.EjecutorConcurrente;
import com.example.demo.support.IsolatedPostgres;
import com.example.demo.support.RelojPruebas;
import com.example.demo.usuario.BloqueoFinancieroUsuario;

@SpringBootTest(properties = "spring.datasource.hikari.connection-init-sql=SET statement_timeout = '30s'")
@IsolatedPostgres
@Import(RelojPruebas.Configuracion.class)
class RegistroFalloTemporalTests {

  private static final Instant FALLO = Instant.parse("2026-12-31T22:59:55Z");
  private static final Instant POSTERIOR = Instant.parse("2026-12-31T23:00:01Z");
  private static final Instant AVISO = Instant.parse("2026-12-31T23:00:05Z");
  private static final LocalDate CORTE = LocalDate.of(2026, 12, 31);
  private static final int LIMITE = 12;
  private static final String ERROR_SINTETICO = "Fallo sintético M5";
  private static final String ERROR_POSTERIOR = "Resultado posterior";

  @Autowired private JdbcClient jdbc;
  @Autowired private PlatformTransactionManager transacciones;
  @Autowired private RelojPruebas reloj;
  @Autowired private GastoRecurrenteEjecucionService gastos;
  @Autowired private IngresoRecurrenteEjecucionService ingresos;
  @Autowired private GastoRecurrenteEjecucionIntentoService intentoGasto;
  @Autowired private IngresoRecurrenteEjecucionIntentoService intentoIngreso;
  @MockitoSpyBean private MovimientoService movimientos;
  @MockitoSpyBean private BloqueoFinancieroUsuario bloqueo;

  @ParameterizedTest(name = "{0}, competencia: {1}")
  @CsvSource({"GASTO,NINGUNA", "INGRESO,NINGUNA", "GASTO,OTRO_FALLO", "INGRESO,OTRO_FALLO",
      "GASTO,EXITO", "INGRESO,EXITO"})
  void elRegistradorConservaElInstanteDelFalloYRespetaElResultadoConcurrente(Tipo tipo, Competencia competencia)
      throws Exception {
    var caso = preparar(tipo);
    var quienFalla = new AtomicReference<Thread>();
    var falloProducido = new AtomicBoolean();
    var instante = new AtomicReference<>(FALLO);
    var registroListo = new CountDownLatch(1);
    var empezarEspera = new CountDownLatch(1);
    var completarCompetidor = new CountDownLatch(1);
    var pidBloqueante = new CompletableFuture<Integer>();

    org.mockito.stubbing.Answer<Object> fallar = invocacion -> {
      if (Thread.currentThread() == quienFalla.get()) {
        falloProducido.set(true);
        throw new IllegalStateException(ERROR_SINTETICO);
      }
      return invocacion.callRealMethod();
    };
    if (tipo == Tipo.GASTO) {
      doAnswer(fallar).when(movimientos).registrarEjecucionGastoRecurrente(any(GastoRecurrenteEjecucion.class), eq(CORTE));
    } else {
      doAnswer(fallar).when(movimientos).registrarEjecucionIngresoRecurrente(any(IngresoRecurrenteEjecucion.class));
    }
    doAnswer(invocacion -> {
      if (Thread.currentThread() == quienFalla.get() && falloProducido.get()) {
        registroListo.countDown();
        esperar(empezarEspera);
      }
      return invocacion.callRealMethod();
    }).when(AopTestUtils.<BloqueoFinancieroUsuario>getUltimateTargetObject(bloqueo)).bloquear(caso.usuario());

    try (var hilos = new EjecutorConcurrente()) {
      var enCurso = hilos.submit(() -> {
        quienFalla.set(Thread.currentThread());
        try (var alcance = reloj.usar(instante::get)) {
          assertThatThrownBy(() -> procesar(caso)).isInstanceOf(IllegalStateException.class)
              .hasMessage(ERROR_SINTETICO);
        }
        return true;
      });
      try {
        esperar(registroListo);
        var otraOperacion = hilos.submit(() -> new TransactionTemplate(transacciones).execute(tx -> {
          bloqueo.bloquear(caso.usuario()).orElseThrow();
          pidBloqueante.complete(jdbc.sql("SELECT pg_backend_pid()").query(Integer.class).single());
          esperar(completarCompetidor);
          completar(caso, competencia);
          return true;
        }));
        int pid = pidBloqueante.get(LIMITE, SECONDS);
        empezarEspera.countDown();
        await().pollInSameThread().atMost(Duration.ofSeconds(LIMITE)).until(() -> jdbc.sql("""
            SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database()
                AND :pid=ANY(pg_blocking_pids(pid)))
            """).param("pid", pid).query(Boolean.class).single());
        assertThat(intentos(caso)).isEmpty();
        instante.set(AVISO);
        completarCompetidor.countDown();
        assertThat(otraOperacion.get(LIMITE, SECONDS)).isTrue();
        assertThat(enCurso.get(LIMITE, SECONDS)).isTrue();
      } finally {
        empezarEspera.countDown();
        completarCompetidor.countDown();
      }
    }
    comprobar(caso, competencia);
  }

  private int procesar(Caso caso) {
    return caso.tipo() == Tipo.GASTO ? gastos.procesarEjecucionesPendientes(caso.usuario(), CORTE)
        : ingresos.procesarEjecucionesPendientes(caso.usuario(), CORTE);
  }

  private void completar(Caso caso, Competencia competencia) {
    if (competencia == Competencia.EXITO) {
      try (var alcance = reloj.fijar(POSTERIOR)) {
        boolean ejecutada = caso.tipo() == Tipo.GASTO ? intentoGasto.intentarEjecutar(caso.obligacion(), CORTE)
            : intentoIngreso.intentarEjecutar(caso.obligacion(), CORTE);
        assertThat(ejecutada).isTrue();
      }
    } else if (competencia == Competencia.OTRO_FALLO) {
      // Fila de control confirmada por quien tiene C2 antes de que lo adquiera el registrador retrasado.
      OffsetDateTime fecha = POSTERIOR.atOffset(ZoneOffset.UTC);
      jdbc.sql("""
          INSERT INTO %s_intentos(ejecucion_id,fecha_intento,resultado,error)
          VALUES (:id,:fecha,'FALLIDO',:error)
          """.formatted(caso.tipo().tabla)).param("id", caso.obligacion()).param("fecha", fecha)
          .param("error", ERROR_POSTERIOR).update();
      jdbc.sql("""
          UPDATE %s SET numero_intentos=1,fecha_ultimo_intento=:fecha,ultimo_error=:error WHERE id=:id
          """.formatted(caso.tipo().tabla)).param("id", caso.obligacion()).param("fecha", fecha)
          .param("error", ERROR_POSTERIOR).update();
    }
  }

  private void comprobar(Caso caso, Competencia competencia) {
    var obligacion = jdbc.sql("""
        SELECT estado,numero_intentos,fecha_ultimo_intento,ultimo_error,movimiento_id IS NOT NULL
        FROM %s WHERE id=:id
        """.formatted(caso.tipo().tabla)).param("id", caso.obligacion()).query((rs, i) -> new Estado(
            rs.getString(1), rs.getInt(2), rs.getObject(3, OffsetDateTime.class).toInstant(),
            rs.getString(4), rs.getBoolean(5))).single();
    var avisos = jdbc.sql("SELECT tipo,fecha_creacion FROM notificaciones WHERE usuario_id=:u ORDER BY id")
        .param("u", caso.usuario()).query((rs, i) -> new Aviso(rs.getString(1),
            rs.getObject(2, OffsetDateTime.class).toInstant())).list();

    switch (competencia) {
      case NINGUNA -> assertAll(
          () -> assertThat(obligacion).isEqualTo(new Estado("PENDIENTE", 1, FALLO, caso.tipo().motivo.mensaje(), false)),
          () -> assertThat(intentos(caso)).containsExactly(new Intento("FALLIDO", FALLO)),
          () -> assertThat(avisos).containsExactly(new Aviso(caso.tipo() + "_RECURRENTE_FALLIDO", AVISO)));
      case OTRO_FALLO -> assertAll(
          () -> assertThat(obligacion).isEqualTo(new Estado("PENDIENTE", 2, POSTERIOR, ERROR_POSTERIOR, false)),
          () -> assertThat(intentos(caso)).containsExactly(new Intento("FALLIDO", FALLO), new Intento("FALLIDO", POSTERIOR)),
          () -> assertThat(avisos).containsExactly(new Aviso(caso.tipo() + "_RECURRENTE_FALLIDO", AVISO)));
      case EXITO -> assertAll(
          () -> assertThat(obligacion).isEqualTo(new Estado("EJECUTADO", 1, POSTERIOR, null, true)),
          () -> assertThat(intentos(caso)).containsExactly(new Intento("EJECUTADO", POSTERIOR)),
          () -> assertThat(avisos).isEmpty());
    }
  }

  private java.util.List<Intento> intentos(Caso caso) {
    return jdbc.sql("SELECT resultado,fecha_intento FROM " + caso.tipo().tabla
        + "_intentos WHERE ejecucion_id=:id ORDER BY fecha_intento,id")
        .param("id", caso.obligacion()).query((rs, i) -> new Intento(rs.getString(1),
            rs.getObject(2, OffsetDateTime.class).toInstant())).list();
  }

  private Caso preparar(Tipo tipo) {
    long u = jdbc.sql("""
        INSERT INTO usuarios(nombre,email,contrasena) VALUES ('Titular M5',:email,'fixture-sintetico') RETURNING id
        """).param("email", "m5-fallo-" + UUID.randomUUID() + "@example.test").query(Long.class).single();
    if (tipo == Tipo.GASTO) {
      long s = jdbc.sql("INSERT INTO sobres(usuario_id,nombre) VALUES (:u,'Sobre M5') RETURNING id")
          .param("u", u).query(Long.class).single();
      jdbc.sql("""
          INSERT INTO gastos_recurrentes(usuario_id,sobre_id,nombre,importe,dia_mes,fecha_alta_negocio)
          VALUES (:u,:s,'Gasto fallo M5',30,31,DATE '2026-12-01')
          """).param("u", u).param("s", s).update();
      jdbc.sql("""
          INSERT INTO movimientos(usuario_id,sobre_id,tipo,importe,concepto,fecha)
          VALUES (:u,:s,'INGRESO',40,'Fondos M5',DATE '2026-12-01')
          """).param("u", u).param("s", s).update();
      assertThat(gastos.generarObligaciones(u, CORTE)).isOne();
    } else {
      jdbc.sql("""
          INSERT INTO ingresos_recurrentes(usuario_id,nombre,importe,dia_mes,fecha_alta_negocio)
          VALUES (:u,'Ingreso fallo M5',30,1,DATE '2026-12-01')
          """).param("u", u).update();
      assertThat(ingresos.generarObligaciones(u, CORTE)).isOne();
    }
    long id = jdbc.sql("""
        SELECT e.id FROM %s e JOIN %s c ON c.id=e.%s_id WHERE c.usuario_id=:u
        """.formatted(tipo.tabla, tipo.tabla.replace("_ejecuciones", ""), tipo.configuracion)).param("u", u).query(Long.class).single();
    return new Caso(tipo, u, id);
  }

  private static void esperar(CountDownLatch puerta) {
    try {
      assertThat(puerta.await(LIMITE, SECONDS)).isTrue();
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new AssertionError(ex);
    }
  }

  private enum Tipo {
    GASTO("gasto_recurrente", MotivoFalloRecurrente.GASTO_TECNICO),
    INGRESO("ingreso_recurrente", MotivoFalloRecurrente.INGRESO_TECNICO);

    private final String configuracion;
    private final String tabla;
    private final MotivoFalloRecurrente motivo;

    Tipo(String configuracion, MotivoFalloRecurrente motivo) {
      this.configuracion = configuracion;
      this.tabla = (configuracion.startsWith("gasto") ? "gastos" : "ingresos") + "_recurrentes_ejecuciones";
      this.motivo = motivo;
    }
  }

  private enum Competencia { NINGUNA, OTRO_FALLO, EXITO }
  private record Caso(Tipo tipo, long usuario, long obligacion) {}
  private record Estado(String estado, int numero, Instant ultimo, String error, boolean tieneMovimiento) {}
  private record Intento(String resultado, Instant fecha) {}
  private record Aviso(String tipo, Instant fecha) {}
}
