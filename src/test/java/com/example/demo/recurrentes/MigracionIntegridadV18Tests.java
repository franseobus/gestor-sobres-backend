package com.example.demo.recurrentes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.IntStream;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.example.demo.presupuesto.MovimientoPresupuestoService;
import com.example.demo.support.IsolatedPostgres;

@SpringBootTest
@IsolatedPostgres
class MigracionIntegridadV18Tests {

  @Autowired private PostgreSQLContainer postgres;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PlatformTransactionManager transacciones;
  @Autowired private MovimientoPresupuestoService presupuesto;

  @Test
  void instalaV1AV18YFlywayRevalidaSinReejecutar() {
    String esquema = "m8_instalacion_v18";
    DataSource fuente = fuente(esquema);
    var flyway = flyway(fuente, esquema, "18");

    assertThat(flyway.migrate().migrationsExecuted).isEqualTo(18);
    var versiones = Arrays.stream(flyway.info().applied()).map(m -> m.getVersion())
        .filter(Objects::nonNull).map(v -> v.getVersion()).toList();
    assertThat(versiones)
        .containsExactlyElementsOf(IntStream.rangeClosed(1, 18).mapToObj(Integer::toString).toList());
    comprobarRestriccionesValidadas(new JdbcTemplate(fuente));
    flyway.validate();
    assertThat(flyway.migrate().migrationsExecuted).isZero();
  }

  @Test
  void conservaLibroSaldosYReferenciasAlActualizarDesdeV17() {
    String esquema = "m8_actualizacion_v17";
    DataSource fuente = fuente(esquema);
    var sql = new JdbcTemplate(fuente);
    flyway(fuente, esquema, "17").migrate();
    prepararConfiguraciones(sql);
    sql.execute("""
        INSERT INTO movimientos (id, usuario_id, sobre_id, tipo, importe, concepto, fecha,
                                 ingreso_recurrente_id, gasto_recurrente_id, periodo_recurrente) VALUES
          (1, 1, NULL, 'INGRESO', 100, 'Abono', '2025-04-01', 1, NULL, '2025-04-01'),
          (2, 1, 1, 'GASTO', 10, 'Cargo', '2025-04-01', NULL, 1, '2025-04-01');
        INSERT INTO movimientos_presupuesto
          (operacion_id, usuario_id, sobre_id, importe, fecha, tipo, movimiento_id) VALUES
          (1, 1, 1, 25, '2025-04-01', 'ASIGNACION', NULL), (2, 1, 1, -5, '2025-04-02', 'RETIRADA', 2);
        INSERT INTO ingresos_recurrentes_ejecuciones
          (id, ingreso_recurrente_id, periodo, fecha_programada, nombre, importe, movimiento_id, estado)
          VALUES (1, 1, '2025-04-01', '2025-04-01', 'Abono', 100, 1, 'EJECUTADO');
        INSERT INTO gastos_recurrentes_ejecuciones
          (id, gasto_recurrente_id, periodo, fecha_programada, nombre, importe, sobre_id, movimiento_id, estado)
          VALUES (1, 1, '2025-04-01', '2025-04-01', 'Cargo', 10, 1, 2, 'EJECUTADO');
        INSERT INTO ingresos_recurrentes_ejecuciones_intentos (id, ejecucion_id, fecha_intento, resultado)
          VALUES (1, 1, '2025-04-01 12:00Z', 'EJECUTADO');
        INSERT INTO gastos_recurrentes_ejecuciones_intentos (id, ejecucion_id, fecha_intento, resultado)
          VALUES (1, 1, '2025-04-01 12:00Z', 'EJECUTADO');
        INSERT INTO notificaciones
          (usuario_id, ejecucion_gasto_id, intento_gasto_id, ejecucion_ingreso_id, intento_ingreso_id, tipo, titulo, mensaje)
          VALUES (1, 1, 1, NULL, NULL, 'GASTO_RECURRENTE_RECUPERADO', 'Cargo', 'Recuperado'),
                 (1, NULL, NULL, 1, 1, 'INGRESO_RECURRENTE_RECUPERADO', 'Abono', 'Recuperado');
        """);
    var antes = libroYReferencias(sql);
    var saldos = saldos(esquema);
    assertThat(saldos.sinAsignar()).isEqualByComparingTo("80");
    assertThat(saldos.saldosSobres().get(1L)).isEqualByComparingTo("10");

    var flyway = flyway(fuente, esquema, "18");
    assertThat(flyway.migrate().migrationsExecuted).isOne();

    assertThat(libroYReferencias(sql)).isEqualTo(antes);
    assertThat(saldos(esquema)).isEqualTo(saldos);
    assertThat(sql.queryForList("SELECT usuario_id FROM gastos_recurrentes_ejecuciones", Long.class))
        .containsExactly(1L);
    assertThat(sql.queryForList("SELECT usuario_id FROM ingresos_recurrentes_ejecuciones", Long.class))
        .containsExactly(1L);
    comprobarRestriccionesValidadas(sql);
  }

  @ParameterizedTest
  @ValueSource(strings = {"23503", "23514"})
  void revierteV18SiV17ContieneUnaInfraccion(String sqlstate) {
    String esquema = "m8_rollback_" + sqlstate;
    DataSource fuente = fuente(esquema);
    var sql = new JdbcTemplate(fuente);
    flyway(fuente, esquema, "17").migrate();
    prepararConfiguraciones(sql);
    sql.update("""
        INSERT INTO gastos_recurrentes_ejecuciones (gasto_recurrente_id, periodo, fecha_programada, sobre_id, estado)
        VALUES (1, '2025-04-01', '2025-04-01', ?, 'PENDIENTE_REVISION')
        """, sqlstate.equals("23503") ? 2 : 1);
    if (sqlstate.equals("23514")) {
      sql.update("""
          INSERT INTO movimientos_presupuesto (operacion_id, usuario_id, sobre_id, importe, fecha, tipo)
          VALUES (1, 1, 1, -5, '2025-04-01', 'ASIGNACION')
          """);
    }
    var antes = libroYReferencias(sql);

    var flyway = flyway(fuente, esquema, "18");
    assertThatSqlstate(catchThrowable(flyway::migrate), sqlstate);

    assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("17");
    assertThat(libroYReferencias(sql)).isEqualTo(antes);
    assertThat(sql.queryForObject("""
        SELECT count(*) FROM information_schema.columns WHERE table_schema = current_schema()
          AND table_name IN ('gastos_recurrentes_ejecuciones', 'ingresos_recurrentes_ejecuciones')
          AND column_name = 'usuario_id'
        """, Long.class)).isZero();
    assertThat(sql.queryForObject("""
        SELECT count(*) FROM pg_trigger WHERE tgname IN ('completar_titular_ejecucion_gasto',
          'completar_titular_ejecucion_ingreso') AND tgrelid IN (
            'gastos_recurrentes_ejecuciones'::regclass, 'ingresos_recurrentes_ejecuciones'::regclass)
        """, Long.class)).isZero();
  }

  @ParameterizedTest
  @ValueSource(strings = {"gasto", "ingreso"})
  void acreditaElTitularAlInsertarYMantieneLaIntegridadAlActualizar(String familia) {
    String esquema = "m8_escrituras_" + familia;
    DataSource fuente = fuente(esquema);
    var sql = new JdbcTemplate(fuente);
    flyway(fuente, esquema, "18").migrate();
    prepararConfiguraciones(sql);
    String tabla = familia + "s_recurrentes_ejecuciones";
    String configuracion = familia + "_recurrente_id";

    assertThat(sql.queryForObject("""
        INSERT INTO %s (id, %s, periodo, fecha_programada)
        VALUES (1, 1, '2025-04-01', '2025-04-01') RETURNING usuario_id
        """.formatted(tabla, configuracion), Long.class)).isEqualTo(1L);
    assertThat(sql.update("""
        INSERT INTO %s (id, usuario_id, %s, periodo, fecha_programada)
        VALUES (2, 2, 2, '2025-06-01', '2025-06-01')
        """.formatted(tabla, configuracion))).isOne();
    assertThatSqlstate(catchThrowable(() -> sql.update("""
        INSERT INTO %s (id, usuario_id, %s, periodo, fecha_programada)
        VALUES (3, 2, 1, '2025-05-01', '2025-05-01')
        """.formatted(tabla, configuracion))), "23503");

    assertThat(sql.update("UPDATE " + tabla + " SET " + configuracion + " = 3 WHERE id = 1")).isOne();
    assertThatSqlstate(catchThrowable(() -> sql.update(
        "UPDATE " + tabla + " SET " + configuracion + " = 2 WHERE id = 1")), "23503");
    assertThatSqlstate(catchThrowable(() -> sql.update("UPDATE " + tabla + " SET usuario_id = 2 WHERE id = 1")), "23503");
    assertThatSqlstate(catchThrowable(() -> sql.update("UPDATE " + tabla + " SET usuario_id = NULL WHERE id = 1")), "23502");

    sql.update("INSERT INTO " + tabla + "_intentos (id, ejecucion_id, fecha_intento, resultado) "
        + "VALUES (1, 1, '2025-04-01 12:00Z', 'FALLIDO')");
    sql.update("""
        INSERT INTO notificaciones (id, usuario_id, ejecucion_%s_id, intento_%s_id, tipo, titulo, mensaje)
        VALUES (1, 1, 1, 1, upper(?) || '_RECURRENTE_FALLIDO', 'Aviso', 'Fallo')
        """.formatted(familia, familia), familia);
    assertThatSqlstate(catchThrowable(() -> sql.update(
        "UPDATE " + tabla + "_intentos SET ejecucion_id = 2 WHERE id = 1")), "23503");
    assertThatSqlstate(catchThrowable(() -> sql.update(
        "UPDATE notificaciones SET ejecucion_" + familia + "_id = 2 WHERE id = 1")), "23503");
    // V13 declara RESTRICT para los intentos de ingreso. Los de gasto usan NO ACTION.
    String rechazoDeBorrado = familia.equals("ingreso") ? "23001" : "23503";
    assertThatSqlstate(catchThrowable(() -> sql.update("DELETE FROM " + tabla + " WHERE id = 1")), rechazoDeBorrado);
    assertThat(sql.queryForMap("SELECT usuario_id, " + configuracion + " FROM " + tabla + " WHERE id = 1"))
        .containsExactlyInAnyOrderEntriesOf(Map.of("usuario_id", 1L, configuracion, 3L));
  }

  private DataSource fuente(String esquema) {
    String url = postgres.getJdbcUrl();
    return new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + esquema,
        postgres.getUsername(), postgres.getPassword());
  }

  private static Flyway flyway(DataSource fuente, String esquema, String version) {
    return Flyway.configure().dataSource(fuente).schemas(esquema).defaultSchema(esquema).target(version).load();
  }

  private static void prepararConfiguraciones(JdbcTemplate sql) {
    sql.execute("""
        INSERT INTO usuarios (id, nombre, email, contrasena) VALUES
          (1, 'Titular', 'titular-m8@example.test', 'sintetica'), (2, 'Ajeno', 'ajeno-m8@example.test', 'sintetica');
        INSERT INTO sobres (id, usuario_id, nombre) VALUES (1, 1, 'Propio'), (2, 2, 'Ajeno');
        INSERT INTO gastos_recurrentes (id, usuario_id, sobre_id, nombre, importe, dia_mes, fecha_alta_negocio) VALUES
          (1, 1, 1, 'Cargo', 10, 1, '2025-01-01'), (2, 2, 2, 'Ajeno', 10, 1, '2025-01-01'),
          (3, 1, 1, 'Otro cargo propio', 10, 1, '2025-01-01');
        INSERT INTO ingresos_recurrentes (id, usuario_id, nombre, importe, dia_mes, fecha_alta_negocio) VALUES
          (1, 1, 'Abono', 100, 1, '2025-01-01'), (2, 2, 'Ajeno', 100, 1, '2025-01-01'),
          (3, 1, 'Otro abono propio', 100, 1, '2025-01-01');
        """);
  }

  private static List<List<String>> libroYReferencias(JdbcTemplate sql) {
    return List.of("movimientos", "movimientos_presupuesto", "gastos_recurrentes_ejecuciones",
        "ingresos_recurrentes_ejecuciones", "gastos_recurrentes_ejecuciones_intentos",
        "ingresos_recurrentes_ejecuciones_intentos", "notificaciones").stream()
        .map(tabla -> sql.queryForList("SELECT "
            + (tabla.endsWith("_ejecuciones") ? "(to_jsonb(f) - 'usuario_id')" : "to_jsonb(f)")
            + "::text FROM " + tabla + " f ORDER BY id", String.class)).toList();
  }

  private MovimientoPresupuestoService.SaldosPresupuesto saldos(String esquema) {
    return new TransactionTemplate(transacciones).execute(tx -> {
      jdbc.execute("SET LOCAL search_path TO " + esquema);
      return presupuesto.consultarSaldos(1L);
    });
  }

  private static void comprobarRestriccionesValidadas(JdbcTemplate sql) {
    assertThat(sql.queryForObject("""
        SELECT count(*) FROM pg_constraint WHERE connamespace = current_schema()::regnamespace AND NOT convalidated
        """, Long.class)).isZero();
    assertThat(sql.queryForObject("""
        SELECT count(*) FROM pg_constraint WHERE connamespace = current_schema()::regnamespace AND convalidated
          AND (conname LIKE '%_titular' OR conname LIKE '%_sin_nan' OR conname LIKE 'fk_notificacion_intento_%_ejecucion'
            OR conname LIKE 'uk_%_usuario_id' OR conname LIKE 'uk_%_intento_ejecucion_id'
            OR conname IN ('chk_movimiento_tipo_origen_recurrente', 'chk_presupuesto_signo_tipo',
                           'chk_gasto_ejecucion_intento_resultado'))
        """, Long.class)).isEqualTo(33L);
  }

  private static void assertThatSqlstate(Throwable error, String sqlstate) {
    while (error != null && !(error instanceof SQLException)) {
      error = error.getCause();
    }
    assertThat(error).isInstanceOfSatisfying(SQLException.class,
        sql -> assertThat(sql.getSQLState()).isEqualTo(sqlstate));
  }
}
