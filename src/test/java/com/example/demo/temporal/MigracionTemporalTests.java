package com.example.demo.temporal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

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
class MigracionTemporalTests {

  private static final List<String> CREACIONES = List.of(
      "usuarios", "sobres", "movimientos", "ingresos_recurrentes", "gastos_recurrentes", "notificaciones");

  private static final List<String> TABLAS = List.of(
      "usuarios", "sobres", "movimientos", "movimientos_presupuesto", "ingresos_recurrentes", "gastos_recurrentes",
      "notificaciones", "gastos_recurrentes_ejecuciones", "ingresos_recurrentes_ejecuciones",
      "gastos_recurrentes_ejecuciones_intentos", "ingresos_recurrentes_ejecuciones_intentos");

  private static final List<String> MARCAS = List.of(
      "usuarios.fecha_creacion", "sobres.fecha_creacion", "movimientos.fecha_creacion",
      "ingresos_recurrentes.fecha_creacion", "gastos_recurrentes.fecha_creacion",
      "notificaciones.fecha_creacion", "notificaciones.fecha_lectura",
      "gastos_recurrentes_ejecuciones.fecha_ultimo_intento", "gastos_recurrentes_ejecuciones.fecha_ejecucion",
      "gastos_recurrentes_ejecuciones.fecha_cancelacion", "ingresos_recurrentes_ejecuciones.fecha_ultimo_intento",
      "ingresos_recurrentes_ejecuciones.fecha_ejecucion", "gastos_recurrentes_ejecuciones_intentos.fecha_intento",
      "ingresos_recurrentes_ejecuciones_intentos.fecha_intento");

  @Autowired private PostgreSQLContainer postgres;
  @Autowired private JdbcClient jdbc;

  @Test
  void unaInstalacionLimpiaInstalaV1AV17ConEsquemaValidadoPorHibernate() {
    assertThat(jdbc.sql("SELECT version::integer FROM flyway_schema_history WHERE success AND version IS NOT NULL ORDER BY installed_rank")
        .query(Integer.class).list()).containsExactlyElementsOf(java.util.stream.IntStream.rangeClosed(1, 17).boxed().toList());
    verificarEsquema(jdbc);
  }

  @Test
  void v16ConvierteLasMarcasDeV15YConservaElContenidoFinanciero() {
    String esquema = "m5_desde_v15";
    String url = postgres.getJdbcUrl();
    var datos = new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + esquema,
        postgres.getUsername(), postgres.getPassword());
    var flyway = Flyway.configure().dataSource(datos).schemas(esquema).defaultSchema(esquema);
    var legado = JdbcClient.create(datos);
    assertThat(flyway.target("15").load().migrate().migrationsExecuted).isEqualTo(15);
    new JdbcTemplate(datos).execute("""
        INSERT INTO usuarios(id,nombre,email,contrasena,fecha_creacion) VALUES
          (1,'Titular M5','v16-sintetico@example.test','sintetica','2026-03-29 02:30');
        INSERT INTO sobres(id,usuario_id,nombre,fecha_creacion) VALUES
          (1,1,'Sobre M5','2026-10-25 02:30');
        INSERT INTO gastos_recurrentes(id,usuario_id,sobre_id,nombre,importe,dia_mes,fecha_creacion,vencimientos_desde,origen_vigencia) VALUES
          (1,1,1,'Cargo acreditado',30,1,'2026-03-29 02:30','2026-10-01','CAMBIO');
        INSERT INTO ingresos_recurrentes(id,usuario_id,nombre,importe,dia_mes,fecha_creacion,vencimientos_desde,origen_vigencia) VALUES
          (1,1,'Abono acreditado',100,1,'2026-03-29 02:30','2026-03-29','LEGADA');
        INSERT INTO movimientos(id,usuario_id,sobre_id,tipo,concepto,importe,fecha,gasto_recurrente_id,
           ingreso_recurrente_id,periodo_recurrente,fecha_creacion) VALUES
          (1,1,1,'GASTO','Cargo acreditado',30,'2026-10-01',1,NULL,'2026-10-01','2026-10-25 02:30'),
          (2,1,NULL,'INGRESO','Abono acreditado',100,'2026-03-29',NULL,1,'2026-03-01','2026-03-29 02:30');
        INSERT INTO movimientos_presupuesto(id,operacion_id,usuario_id,sobre_id,importe,concepto,fecha,tipo)
          VALUES (1,1,1,1,40,'Asignación M5','2026-10-01','ASIGNACION');
        INSERT INTO gastos_recurrentes_ejecuciones(id,gasto_recurrente_id,sobre_id,nombre,importe,periodo,
            fecha_programada,estado,numero_intentos,fecha_ultimo_intento,fecha_ejecucion,fecha_cancelacion,movimiento_id) VALUES
          (1,1,1,'Cargo acreditado',30,'2026-10-01','2026-10-01','EJECUTADO',1,'2026-10-25 02:30','2026-10-25 02:30',NULL,1),
          (2,1,1,'Cargo cancelado',30,'2026-11-01','2026-11-01','CANCELADO',0,NULL,NULL,'2026-11-01 10:00',NULL),
          (3,1,1,NULL,30,'2026-12-01','2026-12-01','PENDIENTE_REVISION',0,NULL,NULL,NULL,NULL);
        INSERT INTO ingresos_recurrentes_ejecuciones(id,ingreso_recurrente_id,periodo,fecha_programada,estado,numero_intentos,
            fecha_ultimo_intento,fecha_ejecucion,movimiento_id,nombre,importe) VALUES
          (1,1,'2026-03-01','2026-03-29','EJECUTADO',1,'2026-03-29 02:30','2026-03-29 02:30',2,'Abono acreditado',100),
          (2,1,'2026-04-01','2026-04-01','PENDIENTE',0,NULL,NULL,NULL,'Abono acreditado',100);
        INSERT INTO gastos_recurrentes_ejecuciones_intentos(id,ejecucion_id,fecha_intento,resultado) VALUES
          (1,1,'2026-10-25 02:30','EJECUTADO');
        INSERT INTO ingresos_recurrentes_ejecuciones_intentos(id,ejecucion_id,fecha_intento,resultado) VALUES
          (1,1,'2026-03-29 02:30','EJECUTADO');
        INSERT INTO notificaciones(id,usuario_id,ejecucion_gasto_id,tipo,titulo,mensaje,fecha_creacion,fecha_lectura)
          VALUES (1,1,3,'OBLIGACION_RECURRENTE_REVISION','Revisión','Fixture M5','2026-10-25 02:30',NULL);
        """);
    var filasAntes = contenidoFuncional(legado);
    var restriccionesAntes = restricciones(legado);
    var nulabilidadAntes = nulabilidad(legado);
    assertThat(flyway.target("16").load().migrate().migrationsExecuted).isOne();

    verificarEsquema(legado);
    assertThat(contenidoFuncional(legado)).isEqualTo(filasAntes);
    assertThat(restricciones(legado)).isEqualTo(restriccionesAntes);
    assertThat(nulabilidad(legado)).isEqualTo(nulabilidadAntes);
    for (String tabla : List.of("gastos_recurrentes", "ingresos_recurrentes")) {
      assertThat(legado.sql("SELECT fecha_alta_negocio FROM " + tabla).query(LocalDate.class).single())
          .isEqualTo(LocalDate.of(2026, 3, 29));
    }
    assertThat(instante(legado, "SELECT fecha_creacion FROM usuarios"))
        .isEqualTo(Instant.parse("2026-03-29T01:30:00Z"));
    assertThat(instante(legado, "SELECT fecha_creacion FROM movimientos WHERE id=1"))
        .isEqualTo(Instant.parse("2026-10-25T01:30:00Z"));
    assertThat(instante(legado, "SELECT fecha_cancelacion FROM gastos_recurrentes_ejecuciones WHERE id=2"))
        .isEqualTo(Instant.parse("2026-11-01T09:00:00Z"));
    assertThat(legado.sql("""
        SELECT fecha_lectura IS NULL
          AND (SELECT fecha_ejecucion IS NULL AND fecha_ultimo_intento IS NULL
               FROM ingresos_recurrentes_ejecuciones WHERE id=2)
        FROM notificaciones WHERE id=1
        """).query(Boolean.class).single()).isTrue();
  }

  private static Instant instante(JdbcClient cliente, String consulta) {
    return cliente.sql(consulta).query(OffsetDateTime.class).single().toInstant();
  }

  private static List<List<String>> contenidoFuncional(JdbcClient cliente) {
    return TABLAS.stream().map(tabla -> cliente.sql("""
        SELECT (to_jsonb(t) - ARRAY['fecha_creacion','fecha_alta_negocio','fecha_lectura',
          'fecha_ultimo_intento','fecha_ejecucion','fecha_cancelacion','fecha_intento'])::text FROM %s t ORDER BY id
        """.formatted(tabla)).query(String.class).list()).toList();
  }

  private static List<String> restricciones(JdbcClient cliente) {
    return cliente.sql("""
        SELECT t.relname || '.' || c.conname || ':' || pg_get_constraintdef(c.oid)
        FROM pg_constraint c JOIN pg_class t ON t.oid=c.conrelid
        WHERE c.connamespace=current_schema()::regnamespace AND c.contype <> 'n' AND t.relname IN (:tablas)
        ORDER BY t.relname,c.conname
        """).param("tablas", TABLAS).query(String.class).list();
  }

  private static List<String> nulabilidad(JdbcClient cliente) {
    return cliente.sql("""
        SELECT table_name || '.' || column_name || ':' || is_nullable FROM information_schema.columns
        WHERE table_schema=current_schema() AND table_name IN (:tablas) AND column_name <> 'fecha_alta_negocio'
        ORDER BY table_name,column_name
        """).param("tablas", TABLAS).query(String.class).list();
  }

  private static void verificarEsquema(JdbcClient cliente) {
    assertThat(cliente.sql("""
        SELECT table_name || '.' || column_name FROM information_schema.columns
        WHERE table_schema=current_schema() AND data_type='timestamp with time zone'
        """).query(String.class).list()).containsExactlyInAnyOrderElementsOf(MARCAS);
    assertThat(cliente.sql("""
        SELECT table_name FROM information_schema.columns WHERE table_schema=current_schema()
          AND column_name='fecha_creacion' AND column_default='clock_timestamp()' AND is_nullable='NO'
        """).query(String.class).list()).containsExactlyInAnyOrderElementsOf(CREACIONES);
    assertThat(cliente.sql("""
        SELECT table_name FROM information_schema.columns WHERE table_schema=current_schema()
          AND column_name='fecha_alta_negocio' AND data_type='date' AND is_nullable='NO'
        """).query(String.class).list()).containsExactlyInAnyOrder("gastos_recurrentes", "ingresos_recurrentes");
  }
}
