package com.example.demo.rendimiento;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.example.demo.support.IsolatedPostgres;

@SpringBootTest
@IsolatedPostgres
class MigracionIndicesFinancierosTests {
  @Autowired private PostgreSQLContainer postgres;

  @Test
  void v17ActualizaDesdeV16SinCambiarMovimientosNiPartidas() {
    String esquema = "m6_desde_v16";
    String url = postgres.getJdbcUrl();
    var fuente = new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + esquema,
        postgres.getUsername(), postgres.getPassword());
    var flyway = Flyway.configure().dataSource(fuente).schemas(esquema).defaultSchema(esquema);
    assertThat(flyway.target("16").load().migrate().migrationsExecuted).isEqualTo(16);
    var jdbc = new JdbcTemplate(fuente);
    jdbc.execute("""
        INSERT INTO usuarios(id, nombre, email, contrasena)
          VALUES (1, 'M6', 'v17@example.test', 'sintética'), (2, 'Otro titular', 'v17-otro@example.test', 'sintética');
        INSERT INTO sobres(id, usuario_id, nombre) VALUES (1, 1, 'Titular M6'), (2, 2, 'Ajeno');
        INSERT INTO movimientos(id, usuario_id, sobre_id, tipo, importe, concepto, fecha)
          VALUES (1, 1, NULL, 'INGRESO', 100, 'Abono', DATE '2026-03-01'),
                 (2, 1, 1, 'GASTO', 20, 'Cargo', DATE '2026-03-31'),
                 (3, 2, 2, 'INGRESO', 70, 'Abono ajeno', DATE '2026-03-31');
        INSERT INTO movimientos_presupuesto(id, operacion_id, usuario_id, sobre_id, tipo, importe, fecha, movimiento_id)
          VALUES (1, 1, 1, 1, 'ASIGNACION', 20, DATE '2026-03-31', 2),
                 (2, 2, 1, 1, 'ASIGNACION', 25, DATE '2026-03-01', NULL);
        """);
    var datos = contenido(jdbc);
    assertThat(indices(jdbc)).isEmpty();

    assertThat(flyway.target("17").load().migrate().migrationsExecuted).isOne();

    assertThat(contenido(jdbc)).isEqualTo(datos);
    assertThat(indices(jdbc)).containsExactly(
        "CREATE INDEX idx_movimientos_usuario_sobre_fecha ON m6_desde_v16.movimientos USING btree (usuario_id, sobre_id, fecha)",
        "CREATE INDEX idx_presupuesto_usuario_sobre_fecha ON m6_desde_v16.movimientos_presupuesto USING btree (usuario_id, sobre_id, fecha)");
    assertThat(flyway.target("17").load().migrate().migrationsExecuted).isZero();
  }

  private static List<List<Map<String, Object>>> contenido(JdbcTemplate jdbc) {
    return List.of(jdbc.queryForList("SELECT * FROM usuarios ORDER BY id"),
        jdbc.queryForList("SELECT * FROM sobres ORDER BY id"), jdbc.queryForList("SELECT * FROM movimientos ORDER BY id"),
        jdbc.queryForList("SELECT * FROM movimientos_presupuesto ORDER BY id"));
  }

  private static List<String> indices(JdbcTemplate jdbc) {
    return jdbc.queryForList("""
        SELECT indexdef FROM pg_indexes
        WHERE schemaname = current_schema()
          AND indexname IN ('idx_movimientos_usuario_sobre_fecha', 'idx_presupuesto_usuario_sobre_fecha')
        ORDER BY indexname
        """, String.class);
  }
}
