package com.example.demo.recurrentes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.example.demo.support.IsolatedPostgres;

@SpringBootTest
@IsolatedPostgres
class MigracionSnapshotsHistoricosTests {

  private static final String ESQUEMA = "a7_actualizacion_historica";

  @Autowired private PostgreSQLContainer postgres;

  @Test
  void aplicaLasMigracionesDesdeV9YConservaLasEjecucionesSinInventarDatos() {
    String url = postgres.getJdbcUrl();
    var datos = new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + ESQUEMA,
        postgres.getUsername(), postgres.getPassword());
    var sql = new JdbcTemplate(datos);
    var jdbc = JdbcClient.create(datos);
    flyway(datos, "9").migrate();
    sql.execute("""
        INSERT INTO usuarios (id, nombre, email, contrasena) VALUES (1, 'Titular', 'historico@example.test', 'sintetica');
        INSERT INTO sobres (id, usuario_id, nombre) VALUES (1, 1, 'Histórico'), (2, 1, 'Actual');
        INSERT INTO gastos_recurrentes (id, usuario_id, sobre_id, nombre, importe, dia_mes, fecha_creacion) VALUES
            (1, 1, 2, 'Configuración actual', 80, 5, '2024-12-20'),
            (2, 1, 2, 'Otro gasto', 75, 5, '2024-12-20');
        INSERT INTO movimientos (id, usuario_id, sobre_id, tipo, concepto, importe, fecha,
                                 gasto_recurrente_id, periodo_recurrente, fecha_creacion) VALUES
            (1, 1, 1, 'GASTO', 'Cargo acreditado', 35, '2025-01-05', 1, '2025-01-01', '2025-01-05 10:00'),
            (2, 1, 1, 'GASTO', 'Cargo distinto', 40, '2025-02-05', 1, '2025-02-01', '2025-02-05 10:00');
        INSERT INTO gastos_recurrentes_ejecuciones (id, gasto_recurrente_id, periodo, fecha_programada,
                estado, numero_intentos, fecha_ultimo_intento, fecha_ejecucion, movimiento_id) VALUES
            (1, 1, '2025-01-01', '2025-01-05', 'EJECUTADO', 1, '2025-01-05 10:00', '2025-01-05 10:00', 1),
            (2, 2, '2025-02-01', '2025-02-05', 'EJECUTADO', 1, '2025-02-05 10:00', '2025-02-05 10:00', 2),
            (3, 1, '2025-03-01', '2025-03-05', 'PENDIENTE', 1, '2025-03-05 10:00', NULL, NULL);
        """);
    flyway(datos, "14").migrate();
    assertThat(fila(jdbc, "gastos_recurrentes_ejecuciones", 1)).containsEntry("nombre", null)
        .containsEntry("importe", null).containsEntry("sobre_id", null);
    sql.execute("""
        UPDATE gastos_recurrentes_ejecuciones SET nombre = 'Cargo distinto' WHERE id = 2;
        INSERT INTO gastos_recurrentes_ejecuciones (id, gasto_recurrente_id, periodo, fecha_programada,
                estado, fecha_cancelacion) VALUES (4, 1, '2025-04-01', '2025-04-05', 'CANCELADO', '2025-04-20');
        INSERT INTO movimientos (id, usuario_id, sobre_id, tipo, concepto, importe, fecha,
                                 gasto_recurrente_id, periodo_recurrente)
            VALUES (4, 1, 1, 'GASTO', 'Cargo de otro periodo', 40, '2025-05-05', 2, '2025-05-01');
        INSERT INTO gastos_recurrentes_ejecuciones (id, gasto_recurrente_id, periodo, fecha_programada,
                estado, fecha_ejecucion, movimiento_id, importe)
            VALUES (5, 2, '2025-04-01', '2025-04-05', 'EJECUTADO', '2025-05-05 10:00', 4, 40);
        INSERT INTO gastos_recurrentes_ejecuciones_intentos (id, ejecucion_id, fecha_intento, resultado, error) VALUES
            (1, 1, '2025-01-05 10:00', 'EJECUTADO', NULL), (2, 2, '2025-02-05 10:00', 'EJECUTADO', NULL),
            (3, 3, '2025-03-05 10:00', 'FALLIDO', 'Fallo anterior');
        INSERT INTO notificaciones (usuario_id, ejecucion_gasto_id, intento_gasto_id, tipo, titulo, mensaje)
            VALUES (1, 3, 3, 'GASTO_RECURRENTE_FALLIDO', 'Fallo', 'Aviso anterior');
        INSERT INTO ingresos_recurrentes (id, usuario_id, nombre, importe, dia_mes, fecha_creacion)
            VALUES (1, 1, 'Ingreso actual', 100, 1, '2025-01-10');
        INSERT INTO movimientos (id, usuario_id, tipo, concepto, importe, fecha, ingreso_recurrente_id,
                periodo_recurrente)
            VALUES (3, 1, 'INGRESO', 'Abono acreditado', 55, '2025-02-01', 1, '2025-02-01');
        INSERT INTO ingresos_recurrentes_ejecuciones (id, ingreso_recurrente_id, periodo, fecha_programada,
                estado, movimiento_id, nombre, importe) VALUES
            (1, 1, '2025-01-01', '2025-01-01', 'PENDIENTE', NULL, 'Alta anterior', 55),
            (2, 1, '2025-02-01', '2025-02-01', 'EJECUTADO', 3, NULL, 55),
            (3, 1, '2025-03-01', '2025-03-01', 'PENDIENTE', NULL, NULL, NULL);
        """);
    var movimientos = jdbc.sql("SELECT * FROM movimientos ORDER BY id").query().listOfRows();
    var intentos = jdbc.sql("SELECT * FROM gastos_recurrentes_ejecuciones_intentos ORDER BY id").query().listOfRows();
    var avisoAnterior = fila(jdbc, "notificaciones", 1);
    var gastoAcreditado = fila(jdbc, "gastos_recurrentes_ejecuciones", 1);
    var gastoContradictorio = fila(jdbc, "gastos_recurrentes_ejecuciones", 2);
    var gastoCancelado = fila(jdbc, "gastos_recurrentes_ejecuciones", 4);
    var otroPeriodo = fila(jdbc, "gastos_recurrentes_ejecuciones", 5);
    var ingresoAcreditado = fila(jdbc, "ingresos_recurrentes_ejecuciones", 2);

    flyway(datos, "15").migrate();
    assertThat(flyway(datos, "15").migrate().migrationsExecuted).isZero();

    assertThat(fila(jdbc, "gastos_recurrentes_ejecuciones", 1))
        .isEqualTo(conCampos(gastoAcreditado,
            Map.of("nombre", "Cargo acreditado", "importe", new BigDecimal("35.00"), "sobre_id", 1L)));
    assertThat(fila(jdbc, "gastos_recurrentes_ejecuciones", 2)).isEqualTo(gastoContradictorio);
    assertThat(fila(jdbc, "gastos_recurrentes_ejecuciones", 3)).containsEntry("estado", "PENDIENTE_REVISION")
        .containsEntry("numero_intentos", 1).containsEntry("nombre", null)
        .containsEntry("importe", null).containsEntry("sobre_id", null);
    assertThat(fila(jdbc, "gastos_recurrentes_ejecuciones", 4)).isEqualTo(gastoCancelado);
    assertThat(fila(jdbc, "gastos_recurrentes_ejecuciones", 5)).isEqualTo(otroPeriodo);
    assertThat(fila(jdbc, "ingresos_recurrentes_ejecuciones", 2))
        .isEqualTo(conCampos(ingresoAcreditado, Map.of("nombre", "Abono acreditado")));
    assertThat(fila(jdbc, "ingresos_recurrentes_ejecuciones", 3)).containsEntry("estado", "PENDIENTE_REVISION")
        .containsEntry("numero_intentos", 0).containsEntry("nombre", null).containsEntry("importe", null);
    assertThat(jdbc.sql("SELECT fecha_programada FROM ingresos_recurrentes_ejecuciones WHERE id = 1")
        .query(LocalDate.class).single()).isEqualTo(LocalDate.of(2025, 1, 10));
    assertThat(jdbc.sql("SELECT * FROM movimientos ORDER BY id").query().listOfRows()).isEqualTo(movimientos);
    assertThat(jdbc.sql("SELECT * FROM gastos_recurrentes_ejecuciones_intentos ORDER BY id").query().listOfRows())
        .isEqualTo(intentos);
    assertThat(fila(jdbc, "notificaciones", 1)).isEqualTo(avisoAnterior);
    assertThat(jdbc.sql("""
        SELECT ejecucion_gasto_id FROM notificaciones WHERE tipo = 'OBLIGACION_RECURRENTE_REVISION'
        AND ejecucion_gasto_id IS NOT NULL ORDER BY ejecucion_gasto_id
        """).query(Long.class).list()).containsExactly(2L, 3L, 4L, 5L);
    assertThat(jdbc.sql("""
        SELECT ejecucion_ingreso_id FROM notificaciones WHERE tipo = 'OBLIGACION_RECURRENTE_REVISION'
        AND ejecucion_ingreso_id IS NOT NULL
        """).query(Long.class).list()).containsExactly(3L);

    assertThat(flyway(datos, "17").migrate().migrationsExecuted).isEqualTo(2);
    var historia = historiaSinTitularDerivado(sql);
    assertThat(flyway(datos, "18").migrate().migrationsExecuted).isOne();
    assertThat(historiaSinTitularDerivado(sql)).isEqualTo(historia);
    assertThat(sql.queryForList("SELECT DISTINCT usuario_id FROM gastos_recurrentes_ejecuciones", Long.class))
        .containsExactly(1L);
    assertThat(sql.queryForList("SELECT DISTINCT usuario_id FROM ingresos_recurrentes_ejecuciones", Long.class))
        .containsExactly(1L);
    assertThat(sql.update("UPDATE gastos_recurrentes_ejecuciones SET numero_intentos = numero_intentos"))
        .isEqualTo(5);
    assertThat(sql.update("UPDATE ingresos_recurrentes_ejecuciones SET numero_intentos = numero_intentos"))
        .isEqualTo(3);
    assertThat(historiaSinTitularDerivado(sql)).isEqualTo(historia);
  }

  private static List<List<String>> historiaSinTitularDerivado(JdbcTemplate sql) {
    return List.of("movimientos", "movimientos_presupuesto", "gastos_recurrentes_ejecuciones",
        "ingresos_recurrentes_ejecuciones", "gastos_recurrentes_ejecuciones_intentos",
        "ingresos_recurrentes_ejecuciones_intentos", "notificaciones").stream()
        .map(tabla -> sql.queryForList("SELECT "
            + (tabla.endsWith("_ejecuciones") ? "(to_jsonb(f) - 'usuario_id')" : "to_jsonb(f)")
            + "::text FROM " + tabla + " f ORDER BY id", String.class)).toList();
  }

  @Test
  void v15DelimitaLaVigenciaLegadaYRegistraHuecosSinCrearObligaciones() {
    String esquema = "a7_huecos";
    var datos = datos(esquema);
    var jdbc = JdbcClient.create(datos);
    flyway(datos, esquema, "14").migrate();
    prepararConfiguracionesLegadas(datos);

    flyway(datos, esquema, "15").migrate();

    LocalDate corte = jdbc.sql("SELECT (CURRENT_TIMESTAMP AT TIME ZONE 'Europe/Madrid')::date")
        .query(LocalDate.class).single();
    assertThat(jdbc.sql("SELECT vencimientos_desde FROM gastos_recurrentes WHERE id = 1")
        .query(LocalDate.class).optional()).contains(corte);
    assertThat(jdbc.sql("SELECT vencimientos_desde FROM ingresos_recurrentes WHERE id = 1")
        .query(LocalDate.class).single()).isEqualTo(corte);
    assertThat(jdbc.sql("SELECT count(*) FROM gastos_recurrentes_ejecuciones").query(Long.class).single()).isEqualTo(2);
    assertThat(jdbc.sql("SELECT count(*) FROM ingresos_recurrentes_ejecuciones").query(Long.class).single()).isEqualTo(1);
    assertThat(jdbc.sql("SELECT periodo FROM recurrencias_huecos_historicos WHERE ingreso_recurrente_id = 1")
        .query(LocalDate.class).list()).contains(LocalDate.of(2025, 3, 1)).doesNotContain(LocalDate.of(2025, 2, 1));
    assertThat(jdbc.sql("SELECT periodo FROM recurrencias_huecos_historicos WHERE gasto_recurrente_id = 1")
        .query(LocalDate.class).list()).contains(LocalDate.of(2025, 3, 1)).doesNotContain(LocalDate.of(2025, 2, 1));
    assertThat(jdbc.sql("SELECT count(*) FROM recurrencias_huecos_historicos WHERE gasto_recurrente_id = 2")
        .query(Long.class).single()).isZero();
  }

  @Test
  void siFallaElAvisoLaMigracionRevierteCambiosDeDatosYEsquema() {
    String esquema = "a7_rollback";
    var datos = datos(esquema);
    var jdbc = JdbcClient.create(datos);
    flyway(datos, esquema, "14").migrate();
    prepararConfiguracionesLegadas(datos);
    new JdbcTemplate(datos).execute("""
        CREATE FUNCTION rechazar_revision() RETURNS trigger LANGUAGE plpgsql AS $$
        BEGIN
            RAISE EXCEPTION 'Fallo sintético de V15';
        END; $$;
        CREATE TRIGGER fallo_revision BEFORE INSERT ON notificaciones
        FOR EACH ROW EXECUTE FUNCTION rechazar_revision();
        """);
    var gasto = fila(jdbc, "gastos_recurrentes_ejecuciones", 1);
    var movimiento = fila(jdbc, "movimientos", 1);
    var pendiente = fila(jdbc, "gastos_recurrentes_ejecuciones", 2);

    assertThatThrownBy(() -> flyway(datos, esquema, "15").migrate()).hasStackTraceContaining("Fallo sintético de V15");

    assertThat(fila(jdbc, "gastos_recurrentes_ejecuciones", 1)).isEqualTo(gasto);
    assertThat(fila(jdbc, "gastos_recurrentes_ejecuciones", 2)).isEqualTo(pendiente);
    assertThat(fila(jdbc, "movimientos", 1)).isEqualTo(movimiento);
    assertThat(jdbc.sql("SELECT count(*) FROM notificaciones").query(Long.class).single()).isZero();
    assertThat(jdbc.sql("""
        SELECT count(*) FROM information_schema.columns
        WHERE table_schema = :esquema AND table_name = 'gastos_recurrentes' AND column_name = 'vencimientos_desde'
        """).param("esquema", esquema).query(Long.class).single()).isZero();
    assertThat(jdbc.sql("""
        SELECT count(*) FROM information_schema.tables
        WHERE table_schema = :esquema AND table_name = 'recurrencias_huecos_historicos'
        """).param("esquema", esquema).query(Long.class).single()).isZero();
    assertThat(flyway(datos, esquema, "14").info().current().getVersion().getVersion()).isEqualTo("14");
  }

  private DataSource datos(String esquema) {
    String url = postgres.getJdbcUrl();
    return new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + esquema,
        postgres.getUsername(), postgres.getPassword());
  }

  private static void prepararConfiguracionesLegadas(DataSource datos) {
    new JdbcTemplate(datos).execute("""
        INSERT INTO usuarios (id, nombre, email, contrasena) VALUES (1, 'Titular', 'legado@example.test', 'sintetica');
        INSERT INTO sobres (id, usuario_id, nombre) VALUES (1, 1, 'Original'), (2, 1, 'Vigente');
        INSERT INTO gastos_recurrentes (id, usuario_id, sobre_id, nombre, importe, dia_mes, fecha_creacion, activo) VALUES
            (1, 1, 2, 'Gasto vigente', 80, 1, '2025-01-10', true),
            (2, 1, 2, 'Gasto inactivo', 40, 1, '2025-01-10', false);
        INSERT INTO ingresos_recurrentes (id, usuario_id, nombre, importe, dia_mes, fecha_creacion)
            VALUES (1, 1, 'Ingreso vigente', 100, 1, '2025-01-10');
        INSERT INTO movimientos (id, usuario_id, sobre_id, tipo, concepto, importe, fecha,
            gasto_recurrente_id, periodo_recurrente)
            VALUES (1, 1, 1, 'GASTO', 'Gasto histórico', 35, '2025-02-25', 1, '2025-02-01');
        INSERT INTO gastos_recurrentes_ejecuciones (id, gasto_recurrente_id, periodo, fecha_programada,
                estado, numero_intentos, fecha_ejecucion, movimiento_id) VALUES
            (1, 1, '2025-02-01', '2025-02-25', 'EJECUTADO', 1, '2025-02-25 10:00', 1),
            (2, 1, '2025-04-01', '2025-04-25', 'PENDIENTE', 0, NULL, NULL);
        INSERT INTO ingresos_recurrentes_ejecuciones (id, ingreso_recurrente_id, periodo, fecha_programada,
                nombre, importe) VALUES (1, 1, '2025-02-01', '2025-02-01', 'Ingreso histórico', 50);
        """);
  }

  private static Flyway flyway(DataSource datos, String esquema, String version) {
    return Flyway.configure().dataSource(datos).schemas(esquema).defaultSchema(esquema).target(version).load();
  }

  private static Flyway flyway(DataSource datos, String version) {
    return Flyway.configure().dataSource(datos).schemas(ESQUEMA).defaultSchema(ESQUEMA).target(version).load();
  }

  private static Map<String, Object> fila(JdbcClient jdbc, String tabla, long id) {
    return jdbc.sql("SELECT * FROM " + tabla + " WHERE id = :id").param("id", id).query().singleRow();
  }

  private static Map<String, Object> conCampos(Map<String, Object> original, Map<String, Object> campos) {
    var esperado = new LinkedHashMap<>(original);
    esperado.putAll(campos);
    return esperado;
  }
}
