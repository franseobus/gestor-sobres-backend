package com.example.demo.temporal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.demo.gasto.GastoRecurrenteEjecucionService;
import com.example.demo.gasto.GastoService;
import com.example.demo.gasto.dto.GastoRecurrenteEjecucionIntentoResponse;
import com.example.demo.ingreso.IngresoService;
import com.example.demo.ingreso.dto.IngresoRequest;
import com.example.demo.notificacion.NotificacionService;
import com.example.demo.notificacion.dto.NotificacionResponse;
import com.example.demo.movimiento.MovimientoService;
import com.example.demo.movimiento.TipoMovimiento;
import com.example.demo.movimiento.dto.MovimientoRequest;
import com.example.demo.seguridad.JwtService;
import com.example.demo.support.IsolatedPostgres;
import com.example.demo.support.RelojPruebas;
import com.example.demo.usuario.BloqueoFinancieroUsuario;

@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@IsolatedPostgres
@Import(RelojPruebas.Configuracion.class)
class MarcasTemporalesTests {
  private static final LocalDate DICIEMBRE = LocalDate.of(2026, 12, 1);
  private static final LocalDate ENERO = DICIEMBRE.plusMonths(1);
  private static final Instant ANTES_DE_MEDIANOCHE = Instant.parse("2026-12-31T22:59:59.999999750Z");
  private static final Instant MICROSEGUNDO_ANTERIOR = Instant.parse("2026-12-31T22:59:59.999999Z");

  @Autowired private JdbcClient jdbc;
  @Autowired private RelojPruebas reloj;
  @Autowired private PlatformTransactionManager transacciones;
  @Autowired private GastoService gastos;
  @Autowired private IngresoService ingresos;
  @Autowired private GastoRecurrenteEjecucionService ejecuciones;
  @Autowired private NotificacionService notificaciones;
  @Autowired private MovimientoService movimientos;
  @Autowired private JwtService jwt;
  @Autowired private JwtDecoder decodificador;
  @Autowired private MockMvc mvc;
  @MockitoSpyBean private BloqueoFinancieroUsuario bloqueo;
  @Value("${app.jwt.expiration-seconds:900}") private long vigenciaJwt;

  @Test
  void elJwtEmitidoMantieneSuDuracionEnInstantesAbsolutos() {
    Titular t = titular();
    var verificado = decodificador.decode(jwt.generarToken(t.usuario(), t.email()));
    assertAll(
        () -> assertThat(Duration.between(verificado.getIssuedAt(), verificado.getExpiresAt()))
            .isEqualTo(Duration.ofSeconds(vigenciaJwt)),
        () -> assertThat(verificado.getClaimAsString("iss")).isEqualTo(JwtService.EMISOR),
        () -> assertThat(verificado.<Long>getClaim(JwtService.CLAIM_USUARIO_ID)).isEqualTo(t.usuario()),
        () -> assertThat(verificado.getHeaders().get("alg")).isEqualTo("HS256"));
  }

  @Test
  @SuppressWarnings("unchecked")
  void emisionYValidacionJwtCompartenUnRelojAbsolutoIncluidaLaTolerancia() {
    Titular t = titular();
    Instant emision = Instant.parse("2026-12-31T23:00:01Z");
    String token;
    Jwt emitido;
    try (var alcance = reloj.fijar(emision)) {
      token = jwt.generarToken(t.usuario(), t.email());
      emitido = decodificador.decode(token);
      assertThat(emitido.getIssuedAt()).isEqualTo(emision);
      assertThat(emitido.getExpiresAt()).isEqualTo(emision.plusSeconds(vigenciaJwt));
    }
    try (var alcance = reloj.fijar(emitido.getExpiresAt().plusSeconds(60))) {
      assertThat(decodificador.decode(token).getIssuedAt()).isEqualTo(emision);
    }
    try (var alcance = reloj.fijar(emitido.getExpiresAt().plusSeconds(61))) {
      assertThatThrownBy(() -> decodificador.decode(token)).isInstanceOf(JwtValidationException.class);
    }

    var validador = (OAuth2TokenValidator<Jwt>) ReflectionTestUtils.getField(decodificador, "jwtValidator");
    var futuro = Jwt.withTokenValue("jwt-para-validacion-en-memoria")
        .headers(h -> h.putAll(emitido.getHeaders())).claims(c -> c.putAll(emitido.getClaims()))
        .notBefore(emision.plusSeconds(61)).build();
    try (var alcance = reloj.fijar(emision)) {
      assertThat(validador.validate(futuro).hasErrors()).isTrue();
    }
    try (var alcance = reloj.fijar(emision.plusSeconds(1))) {
      assertThat(validador.validate(futuro).hasErrors()).isFalse();
    }
  }

  @ParameterizedTest(name = "sesión PostgreSQL {0}")
  @ValueSource(strings = {"UTC", "Europe/Madrid"})
  void laAplicacionRegistraAmbasDosYMediaYRestConservaSuFormatoLocal(String zona) throws Exception {
    Titular t = titular();
    var dosYMedia = List.of(Instant.parse("2026-10-25T00:30:00Z"), Instant.parse("2026-10-25T01:30:00Z"));
    LocalDate fechaEconomica = LocalDate.of(2026, 10, 1);
    for (Instant instante : dosYMedia) {
      long movimiento;
      try (var alcance = reloj.fijar(instante)) {
        movimiento = enZona(zona, () -> movimientos.crearMovimiento(t.usuario(), new MovimientoRequest(
            "Movimiento M5", BigDecimal.TEN, TipoMovimiento.INGRESO, fechaEconomica, t.sobre(), null)).id());
      }
      assertThat(enZona(zona, () -> jdbc.sql("SELECT fecha_creacion FROM movimientos WHERE id=:id")
          .param("id", movimiento).query(OffsetDateTime.class).single().toInstant())).isEqualTo(instante);
      mvc.perform(get("/api/movimientos/{id}", movimiento)
          .header("Authorization", "Bearer " + jwt.generarToken(t.usuario(), t.email())))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.fecha").value(fechaEconomica.toString()))
          .andExpect(jsonPath("$.fechaCreacion").value("2026-10-25T02:30:00"));
    }
  }

  @ParameterizedTest(name = "sesión PostgreSQL {0}")
  @ValueSource(strings = {"UTC", "Europe/Madrid"})
  void noGeneraDiciembreParaUnGastoDadoDeAltaEnEneroEnMadrid(String zona) {
    Titular titular = titular();
    long gasto = enZona(zona, () -> configurar(titular, 31, "ALTA", null, "2026-12-31T23:05:00Z"));
    var transaccionesVerificadas = new AtomicInteger();
    doAnswer(invocacion -> {
      Object usuario = invocacion.callRealMethod();
      // El generador ya abrió su propia transacción y adquirió C2. Esta es su conexión.
      fijarZonaDeLaTransaccion(zona);
      transaccionesVerificadas.incrementAndGet();
      return usuario;
    }).when(AopTestUtils.<BloqueoFinancieroUsuario>getUltimateTargetObject(bloqueo)).bloquear(titular.usuario());

    ejecuciones.generarObligaciones(titular.usuario(), ENERO);
    var alAlta = programadas(gasto);
    ejecuciones.generarObligaciones(titular.usuario(), ENERO.withDayOfMonth(31));
    ejecuciones.generarObligaciones(titular.usuario(), ENERO.withDayOfMonth(31));

    assertAll(
        () -> assertThat(transaccionesVerificadas).hasValue(3),
        () -> assertThat(alAlta).as("vencimientos en el día del alta").isEmpty(),
        () -> assertThat(programadas(gasto)).containsExactly(ENERO.withDayOfMonth(31)));
  }

  @Test
  void conservaElDiaDeAltaYElInstanteDeCreacionEnElUltimoMicrosegundo() {
    var t = titular();
    long ingreso;
    try (var alcance = reloj.fijar(ANTES_DE_MEDIANOCHE)) {
      ingreso = ingresos.crearIngreso(t.usuario(), new IngresoRequest("Ingreso antes de medianoche", BigDecimal.TEN)).id();
    }
    var alta = jdbc.sql("""
        SELECT i.fecha_alta_negocio::text AS alta, e.fecha_programada::text AS programada,
               (i.fecha_creacion AT TIME ZONE 'Europe/Madrid')::date::text AS dia_creacion,
               i.fecha_creacion
        FROM ingresos_recurrentes i JOIN ingresos_recurrentes_ejecuciones e ON e.ingreso_recurrente_id=i.id
        WHERE i.id=:id
        """).param("id", ingreso).query((rs, num) -> new Alta(rs.getString("alta"), rs.getString("programada"),
            rs.getString("dia_creacion"), rs.getObject("fecha_creacion", OffsetDateTime.class).toInstant())).single();
    String vispera = ENERO.minusDays(1).toString();
    assertThat(alta).isEqualTo(new Alta(vispera, vispera, vispera, MICROSEGUNDO_ANTERIOR));
  }

  @Test
  void m1ConservaElDiaDelCargoRegistradoEnElUltimoMicrosegundo() {
    var t = titular();
    long gasto = configurar(t, 31, "ALTA", null, "2026-12-01T12:00:00Z");
    jdbc.sql("""
        INSERT INTO movimientos(usuario_id,sobre_id,tipo,importe,concepto,fecha)
        VALUES (:u,:s,'INGRESO',30,'Fondos M5', :p)
        """).param("u", t.usuario()).param("s", t.sobre()).param("p", DICIEMBRE).update();
    LocalDate vispera = ENERO.minusDays(1);
    try (var alcance = reloj.fijar(ANTES_DE_MEDIANOCHE)) {
      assertThat(ejecuciones.generarObligaciones(t.usuario(), vispera)).isOne();
      assertThat(ejecuciones.procesarEjecucionesPendientes(t.usuario(), vispera)).isOne();
    }
    var marcas = jdbc.sql("""
        SELECT m.fecha_creacion, e.fecha_ultimo_intento, e.fecha_ejecucion, i.fecha_intento
        FROM gastos_recurrentes_ejecuciones e JOIN movimientos m ON m.id=e.movimiento_id
        JOIN gastos_recurrentes_ejecuciones_intentos i ON i.ejecucion_id=e.id
        WHERE e.gasto_recurrente_id=:id
        """).param("id", gasto).query((rs, num) -> List.of(
            rs.getObject(1, OffsetDateTime.class).toInstant(), rs.getObject(2, OffsetDateTime.class).toInstant(),
            rs.getObject(3, OffsetDateTime.class).toInstant(), rs.getObject(4, OffsetDateTime.class).toInstant())).single();
    assertAll(
        () -> assertThat(marcas).hasSize(4).containsOnly(MICROSEGUNDO_ANTERIOR),
        () -> assertThat(gastos.obtenerGasto(t.usuario(), gasto).ultimaEjecucion()).isEqualTo(vispera));
  }

  @ParameterizedTest(name = "mes de M1 en {0}")
  @ValueSource(strings = {"UTC", "Pacific/Kiritimati"})
  void m1ConservaUnVencimientoDeDiciembreAunqueLaSesionOmitaElDia(String zona) {
    var t = titular();
    long gasto = configurar(t, 31, "ALTA", null, "1994-12-01T12:00:00Z");
    long ejecucion = cargo(t, gasto, LocalDate.of(1994, 12, 1), "1994-12-31T22:30:00Z", 30, "EJECUTADO");
    jdbc.sql("UPDATE gastos_recurrentes_ejecuciones SET fecha_programada=DATE '1994-12-31' WHERE id=:id")
        .param("id", ejecucion).update();
    jdbc.sql("UPDATE movimientos SET fecha=DATE '1994-12-31' WHERE gasto_recurrente_id=:id")
        .param("id", gasto).update();

    var fecha = enZona(zona, () -> gastos.obtenerGasto(t.usuario(), gasto).ultimaEjecucion());
    assertThat(fecha).isEqualTo(LocalDate.of(1994, 12, 31));
  }

  @Test
  void conservaElCorteDeCambioYLegadaIncluidoElCasoSinVigenciaAcreditada() {
    Titular t = titular();
    LocalDate corte = ENERO.plusMonths(1);
    long alta = configurar(t, 31, "ALTA", null, "2026-12-01T12:00:00Z");
    long cambio = configurar(t, 31, "CAMBIO", corte, "2026-12-01T12:00:00Z");
    long legada = configurar(t, 31, "LEGADA", corte, "2026-12-01T12:00:00Z");
    long sinVigencia = configurar(t, 31, "LEGADA", null, "2026-12-01T12:00:00Z");
    LocalDate febrero = corte.withDayOfMonth(28);

    ejecuciones.generarObligaciones(t.usuario(), febrero);
    ejecuciones.generarObligaciones(t.usuario(), febrero);

    assertAll(
        () -> assertThat(programadas(alta)).containsExactly(DICIEMBRE.withDayOfMonth(31),
            ENERO.withDayOfMonth(31), febrero),
        () -> assertThat(programadas(cambio)).containsExactly(febrero),
        () -> assertThat(programadas(legada)).containsExactly(febrero),
        () -> assertThat(programadas(sinVigencia)).isEmpty(),
        () -> assertThat(jdbc.sql("SELECT vencimientos_desde FROM gastos_recurrentes WHERE id=:id")
            .param("id", cambio).query(LocalDate.class).single()).isEqualTo(corte));
  }

  @ParameterizedTest(name = "febrero de {0}, días 29 a 31")
  @ValueSource(ints = {2027, 2028})
  void recuperaFebreroConLaFechaProgramadaYUnSoloCargoPorConfiguracion(int anio) {
    Titular t = titular();
    LocalDate febrero = YearMonth.of(anio, 2).atDay(1);
    LocalDate ultimoDia = YearMonth.from(febrero).atEndOfMonth();
    LocalDate corte = febrero.plusMonths(1);
    List<Long> configuraciones = List.of(
        configurar(t, 29, "ALTA", null, anio + "-02-01T12:00:00Z"),
        configurar(t, 30, "ALTA", null, anio + "-02-01T12:00:00Z"),
        configurar(t, 31, "ALTA", null, anio + "-02-01T12:00:00Z"));
    jdbc.sql("""
        INSERT INTO movimientos(usuario_id,sobre_id,tipo,importe,concepto,fecha)
        VALUES (:u,:s,'INGRESO',100,'Fondos M5',:fecha)
        """).param("u", t.usuario()).param("s", t.sobre()).param("fecha", febrero).update();

    for (int repeticion = 0; repeticion < 2; repeticion++) {
      ejecuciones.generarObligaciones(t.usuario(), corte);
      ejecuciones.procesarEjecucionesPendientes(t.usuario(), corte);
    }

    assertThat(configuraciones).allSatisfy(gasto -> assertThat(programadas(gasto)).containsExactly(ultimoDia));
    assertThat(jdbc.sql("""
        SELECT fecha FROM movimientos WHERE usuario_id=:u AND tipo='GASTO' ORDER BY id
        """).param("u", t.usuario()).query(LocalDate.class).list()).containsExactly(ultimoDia, ultimoDia, ultimoDia);
    assertThat(jdbc.sql("""
        SELECT count(*) FROM gastos_recurrentes_ejecuciones_intentos i
        JOIN gastos_recurrentes_ejecuciones e ON e.id=i.ejecucion_id
        JOIN gastos_recurrentes g ON g.id=e.gasto_recurrente_id
        WHERE g.usuario_id=:u AND e.estado='EJECUTADO'
        """).param("u", t.usuario()).query(Long.class).single()).isEqualTo(3L);
  }

  @ParameterizedTest(name = "sesión PostgreSQL {0}")
  @ValueSource(strings = {"UTC", "Europe/Madrid"})
  void elListadoProyectaEnMadridElRegistroAcreditadoAmbosLadosDeMedianoche(String zona) throws Exception {
    Titular t = titular();
    var configuraciones = enZona(zona, () -> {
      long antes = configurar(t, 1, "ALTA", null, "2026-11-01T12:00:00Z");
      long despues = configurar(t, 1, "ALTA", null, "2026-11-01T12:00:00Z");
      long sinCargoAcreditado = configurar(t, 1, "ALTA", null, "2026-11-01T12:00:00Z");
      cargo(t, antes, DICIEMBRE, "2026-12-31T22:59:59Z", 30, "EJECUTADO");
      cargo(t, despues, DICIEMBRE, "2026-12-31T23:00:01Z", 30, "EJECUTADO");
      cargo(t, despues, ENERO, "2027-01-15T12:30:00Z", 31, "EJECUTADO");
      long revisar = cargo(t, sinCargoAcreditado, DICIEMBRE, "2027-01-16T12:30:00Z", 30, "EJECUTADO");
      aviso(t, revisar, null, "2027-01-16T12:30:00Z");
      cargo(t, sinCargoAcreditado, ENERO, "2027-01-17T12:30:00Z", 30, "PENDIENTE_REVISION");
      return List.of(antes, despues, sinCargoAcreditado);
    });

    var listado = enZona(zona, () -> gastos.listarGastos(t.usuario()));
    assertAll(
        () -> assertThat(listado.stream().filter(g -> g.id().equals(configuraciones.get(0))).findFirst().orElseThrow()
            .ultimaEjecucion()).isEqualTo(ENERO.minusDays(1)),
        () -> assertThat(listado.stream().filter(g -> g.id().equals(configuraciones.get(1))).findFirst().orElseThrow()
            .ultimaEjecucion()).isEqualTo(ENERO),
        () -> assertThat(listado.stream().filter(g -> g.id().equals(configuraciones.get(2))).findFirst().orElseThrow()
            .ultimaEjecucion()).isNull(),
        () -> mvc.perform(get("/api/gastos-recurrentes/{id}", configuraciones.get(2))
            .header("Authorization", "Bearer " + jwt.generarToken(t.usuario(), t.email())))
            .andExpect(status().isOk()).andExpect(jsonPath("$.ultimaEjecucion").doesNotExist()));
  }

  @ParameterizedTest(name = "sesión PostgreSQL {0}")
  @ValueSource(strings = {"UTC", "Europe/Madrid"})
  void lasDosVecesQueSonLasDosYMediaConservanIdentidadYOrdenCronologico(String zona) {
    Titular t = titular();
    RegistroOctubre registro = enZona(zona, () -> {
      long g = configurar(t, 1, "ALTA", null, "2026-10-01T12:00:00Z");
      long obligacion = obligacion(t, g, LocalDate.of(2026, 10, 1), null, "PENDIENTE");
      var horas = List.of("2026-10-25T00:30:00Z", "2026-10-25T00:50:00Z",
          "2026-10-25T01:10:00Z", "2026-10-25T01:30:00Z");
      List<Long> intentos = horas.stream().map(marca -> intento(obligacion, marca)).toList();
      List<Long> avisos = java.util.stream.IntStream.range(0, horas.size()).mapToObj(
          i -> aviso(t, obligacion, intentos.get(i), horas.get(i))).toList();
      return new RegistroOctubre(g, obligacion, intentos, avisos);
    });
    var historia = enZona(zona, () -> gastos.consultarHistorial(t.usuario(), registro.gasto()));
    var avisos = enZona(zona, () -> notificaciones.consultarNotificaciones(t.usuario()));
    long distintas = jdbc.sql("""
        SELECT count(DISTINCT fecha_intento) FROM gastos_recurrentes_ejecuciones_intentos WHERE ejecucion_id=:id
        """).param("id", registro.obligacion()).query(Long.class).single();

    assertAll(
        () -> assertThat(distintas).as("marcas técnicas distintas para cuatro instantes").isEqualTo(4L),
        () -> assertThat(historia).extracting(GastoRecurrenteEjecucionIntentoResponse::id)
            .containsExactlyElementsOf(registro.intentos()),
        () -> assertThat(avisos).extracting(NotificacionResponse::id)
            .containsExactlyElementsOf(registro.avisos().reversed()));
  }

  @ParameterizedTest(name = "sesión PostgreSQL {0}")
  @ValueSource(strings = {"UTC", "Europe/Madrid"})
  void elSaltoDeMarzoConservaLaHoraCivilDeMadridEnLasProyecciones(String zona) {
    Titular t = titular();
    String registroReal = "2026-03-29T02:30:00Z";
    long gasto = enZona(zona, () -> {
      long g = configurar(t, 1, "ALTA", null, "2026-03-01T12:00:00Z");
      long o = obligacion(t, g, LocalDate.of(2026, 3, 1), null, "PENDIENTE");
      aviso(t, o, intento(o, registroReal), registroReal);
      return g;
    });

    var historia = enZona(zona, () -> gastos.consultarHistorial(t.usuario(), gasto));
    var avisos = enZona(zona, () -> notificaciones.consultarNotificaciones(t.usuario()));
    LocalDateTime esperado = LocalDateTime.of(2026, 3, 29, 4, 30);
    assertAll(
        () -> assertThat(historia).extracting(GastoRecurrenteEjecucionIntentoResponse::fechaIntento)
            .containsExactly(esperado),
        () -> assertThat(avisos).extracting(NotificacionResponse::fechaCreacion).containsExactly(esperado));
  }

  @Test
  void elDefaultDeRegistroRepresentaElEventoYNoElInicioDeLaTransaccion() {
    Titular t = titular();
    enZona("UTC", () -> {
      LocalDateTime inicio = jdbc.sql("SELECT LOCALTIMESTAMP").query(LocalDateTime.class).single();
      LocalDateTime antesDelAlta = jdbc.sql("SELECT clock_timestamp()::timestamp").query(LocalDateTime.class).single();
      assertThat(antesDelAlta).isAfter(inicio);

      long id = jdbc.sql("""
          INSERT INTO movimientos(usuario_id,tipo,importe,concepto,fecha)
          VALUES (:u,'INGRESO',100,'Registro M5',:fecha) RETURNING id
          """).param("u", t.usuario()).param("fecha", ENERO).query(Long.class).single();
      LocalDateTime registrado = jdbc.sql("SELECT fecha_creacion AT TIME ZONE 'UTC' FROM movimientos WHERE id=:id")
          .param("id", id).query(LocalDateTime.class).single();
      assertThat(registrado).isAfterOrEqualTo(antesDelAlta);
      return id;
    });
  }

  private <T> T enZona(String zona, Supplier<T> consulta) {
    return new TransactionTemplate(transacciones).execute(tx -> {
      fijarZonaDeLaTransaccion(zona);
      return consulta.get();
    });
  }

  private void fijarZonaDeLaTransaccion(String zona) {
    jdbc.sql("SELECT set_config('TimeZone', :zona, true)").param("zona", zona).query(String.class).single();
    assertThat(jdbc.sql("SHOW TimeZone").query(String.class).single()).isEqualTo(zona);
  }

  private Titular titular() {
    String email = "m5-" + UUID.randomUUID() + "@example.test";
    long u = jdbc.sql("""
        INSERT INTO usuarios(nombre,email,contrasena) VALUES ('Titular M5',:email,'fixture-sintetico') RETURNING id
        """).param("email", email).query(Long.class).single();
    long s = jdbc.sql("INSERT INTO sobres(usuario_id,nombre) VALUES (:u,'Sobre M5') RETURNING id")
        .param("u", u).query(Long.class).single();
    return new Titular(u, s, email);
  }

  private long configurar(Titular t, int dia, String origen, LocalDate corte, String instante) {
    return jdbc.sql("""
        INSERT INTO gastos_recurrentes(usuario_id,sobre_id,nombre,importe,dia_mes,origen_vigencia,vencimientos_desde,fecha_creacion,fecha_alta_negocio)
        VALUES (:u,:s,'Gasto M5',30,:d,:o,:c,CAST(:marca AS timestamptz),
            (CAST(:marca AS timestamptz) AT TIME ZONE 'Europe/Madrid')::date) RETURNING id
        """).param("u", t.usuario()).param("s", t.sobre()).param("d", dia).param("o", origen)
        .param("c", corte).param("marca", instante).query(Long.class).single();
  }

  private List<LocalDate> programadas(long gasto) {
    return jdbc.sql("""
        SELECT fecha_programada FROM gastos_recurrentes_ejecuciones WHERE gasto_recurrente_id=:id ORDER BY periodo
        """).param("id", gasto).query(LocalDate.class).list();
  }

  private long cargo(Titular t, long gasto, LocalDate periodo, String instante, int importe, String estado) {
    long movimiento = jdbc.sql("""
        INSERT INTO movimientos(usuario_id,sobre_id,tipo,importe,concepto,fecha,gasto_recurrente_id,periodo_recurrente,fecha_creacion)
        VALUES (:u,:s,'GASTO',:importe,'Gasto M5',:p,:g,:p,CAST(:marca AS timestamptz)) RETURNING id
        """).param("u", t.usuario()).param("s", t.sobre()).param("g", gasto).param("p", periodo)
        .param("importe", importe).param("marca", instante).query(Long.class).single();
    return obligacion(t, gasto, periodo, movimiento, estado);
  }

  private long obligacion(Titular t, long gasto, LocalDate periodo, Long movimiento, String estado) {
    return jdbc.sql("""
        INSERT INTO gastos_recurrentes_ejecuciones(gasto_recurrente_id,sobre_id,nombre,importe,periodo,fecha_programada,movimiento_id,estado)
        VALUES (:g,:s,'Gasto M5',30,:p,:p,:m,:estado) RETURNING id
        """).param("s", t.sobre()).param("g", gasto).param("p", periodo)
        .param("m", movimiento).param("estado", estado).query(Long.class).single();
  }

  private long intento(long obligacion, String instante) {
    return jdbc.sql("""
        INSERT INTO gastos_recurrentes_ejecuciones_intentos(ejecucion_id,fecha_intento,resultado)
        VALUES (:id,CAST(:marca AS timestamptz),'FALLIDO') RETURNING id
        """).param("id", obligacion).param("marca", instante).query(Long.class).single();
  }

  private long aviso(Titular t, long obligacion, Long intento, String instante) {
    return jdbc.sql("""
        INSERT INTO notificaciones(usuario_id,ejecucion_gasto_id,intento_gasto_id,tipo,titulo,mensaje,fecha_creacion)
        VALUES (:u,:o,:i,:tipo,'Aviso M5','Fixture M5',CAST(:marca AS timestamptz)) RETURNING id
        """).param("u", t.usuario()).param("o", obligacion).param("i", intento).param("marca", instante)
        .param("tipo", intento == null ? "OBLIGACION_RECURRENTE_REVISION" : "GASTO_RECURRENTE_FALLIDO")
        .query(Long.class).single();
  }

  private record Titular(long usuario, long sobre, String email) {}
  private record Alta(String alta, String programada, String diaCreacion, Instant instante) {}
  private record RegistroOctubre(long gasto, long obligacion, List<Long> intentos, List<Long> avisos) {}
}
