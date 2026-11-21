package com.example.demo;

import static com.example.demo.movimiento.TipoMovimiento.GASTO;
import static com.example.demo.movimiento.TipoMovimiento.INGRESO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.example.demo.movimiento.MovimientoService;
import com.example.demo.movimiento.dto.CoberturaMovimientoRequest;
import com.example.demo.movimiento.dto.MovimientoRequest;
import com.example.demo.presupuesto.MovimientoPresupuestoService;
import com.example.demo.support.IsolatedPostgres;

@SpringBootTest
@IsolatedPostgres
@Transactional
class IntegridadRelacionalContableTests {
  private static final long TITULAR = 101L;
  private static final long SOBRE_VIGENTE = 101L;
  private static final long SOBRE_HISTORICO = 103L;
  private static final LocalDate FECHA = LocalDate.of(2025, 4, 1);

  @Autowired private JdbcTemplate jdbc;
  @Autowired private MovimientoService movimientos;
  @Autowired private MovimientoPresupuestoService presupuesto;

  @BeforeAll
  static void comprobarVersion(@Autowired JdbcTemplate jdbc) {
    assertThat(jdbc.queryForObject("SHOW server_version_num", String.class)).isEqualTo("180006");
  }

  @BeforeEach
  void prepararReferenciasValidas() {
    jdbc.execute("""
        INSERT INTO usuarios (id, nombre, email, contrasena) VALUES
          (101, 'Titular', 'titular-m8@example.test', 'sintetica'),
          (102, 'Otro titular', 'otro-m8@example.test', 'sintetica');
        INSERT INTO sobres (id, usuario_id, nombre, activo) VALUES
          (101, 101, 'Vigente', true), (102, 102, 'Ajeno', true),
          (103, 101, 'Histórico', true), (104, 101, 'Histórico desactivado', false);
        INSERT INTO ingresos_recurrentes
          (id, usuario_id, nombre, importe, dia_mes, fecha_creacion, fecha_alta_negocio) VALUES
          (101, 101, 'Ingreso propio', 10, 1, '2025-01-01 12:00Z', '2025-01-01'),
          (102, 102, 'Ingreso ajeno', 10, 1, '2025-01-01 12:00Z', '2025-01-01');
        INSERT INTO gastos_recurrentes
          (id, usuario_id, sobre_id, nombre, importe, dia_mes, fecha_creacion, fecha_alta_negocio) VALUES
          (101, 101, 101, 'Gasto propio', 10, 1, '2025-01-01 12:00Z', '2025-01-01'),
          (102, 102, 102, 'Gasto ajeno', 10, 1, '2025-01-01 12:00Z', '2025-01-01');
        INSERT INTO movimientos (id, usuario_id, sobre_id, tipo, importe, concepto, fecha,
                                 ingreso_recurrente_id, gasto_recurrente_id, periodo_recurrente) VALUES
          (101, 102, NULL, 'INGRESO', 10, 'Abono ajeno', '2025-04-01', 102, NULL, '2025-04-01'),
          (102, 102, 102, 'GASTO', 10, 'Cargo ajeno', '2025-04-01', NULL, 102, '2025-04-01');
        INSERT INTO ingresos_recurrentes_ejecuciones
          (id, ingreso_recurrente_id, periodo, fecha_programada, nombre, importe) VALUES
          (101, 101, '2025-01-01', '2025-01-01', 'Ingreso propio', 10),
          (102, 101, '2025-02-01', '2025-02-01', 'Ingreso propio', 10),
          (103, 102, '2025-01-01', '2025-01-01', 'Ingreso ajeno', 10);
        INSERT INTO gastos_recurrentes_ejecuciones
          (id, gasto_recurrente_id, periodo, fecha_programada, nombre, importe, sobre_id) VALUES
          (101, 101, '2025-01-01', '2025-01-01', 'Gasto propio', 10, 101),
          (102, 101, '2025-02-01', '2025-02-01', 'Gasto propio', 10, 101),
          (103, 102, '2025-01-01', '2025-01-01', 'Gasto ajeno', 10, 102);
        INSERT INTO ingresos_recurrentes_ejecuciones_intentos (id, ejecucion_id, fecha_intento, resultado, error) VALUES
          (102, 102, '2025-02-01 12:00Z', 'FALLIDO', 'Fallo anterior'),
          (103, 103, '2025-01-01 12:00Z', 'FALLIDO', 'Fallo anterior');
        INSERT INTO gastos_recurrentes_ejecuciones_intentos (id, ejecucion_id, fecha_intento, resultado, error) VALUES
          (102, 102, '2025-02-01 12:00Z', 'FALLIDO', 'Fallo anterior'),
          (103, 103, '2025-01-01 12:00Z', 'FALLIDO', 'Fallo anterior');
        """);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("escriturasInvalidas")
  void postgresDebeRechazarLaEscritura(String caso, String sqlstateEsperado, String sql) {
    int filas;
    try {
      filas = jdbc.update(sql);
    } catch (DataAccessException error) {
      if (error.getMostSpecificCause() instanceof SQLException causa
          && sqlstateEsperado.equals(causa.getSQLState())) {
        return;
      }
      throw error;
    }

    assertThat(filas).as("filas afectadas por el INSERT de %s", caso).isEqualTo(1);
    fail("RED M8: PostgreSQL aceptó una fila en %s. Sin SQLSTATE de error, se esperaba %s."
        .formatted(caso, sqlstateEsperado));
  }

  private static Stream<Arguments> escriturasInvalidas() {
    return Stream.of(
        arguments("movimiento con sobre ajeno", "23503", """
            INSERT INTO movimientos (usuario_id, sobre_id, tipo, importe, concepto, fecha)
            VALUES (101, 102, 'INGRESO', 10, 'Abono', '2025-04-01')
            """),
        arguments("movimiento con ingreso recurrente ajeno", "23503",
            movimientoRecurrente("ingreso", 102, "INGRESO", "NULL")),
        arguments("movimiento con gasto recurrente ajeno", "23503",
            movimientoRecurrente("gasto", 102, "GASTO", "101")),
        arguments("partida con sobre ajeno", "23503", partida(102, "ASIGNACION", "10", "NULL")),
        arguments("partida con movimiento ajeno", "23503", partida(101, "ASIGNACION", "10", "102")),
        arguments("gasto recurrente con sobre ajeno", "23503", """
            INSERT INTO gastos_recurrentes (usuario_id, sobre_id, nombre, importe, dia_mes, fecha_alta_negocio)
            VALUES (101, 102, 'Configuración', 10, 1, '2025-01-01')
            """),
        arguments("ejecución de gasto con sobre histórico ajeno", "23503", """
            INSERT INTO gastos_recurrentes_ejecuciones
              (gasto_recurrente_id, periodo, fecha_programada, nombre, importe, sobre_id)
            VALUES (101, '2025-04-01', '2025-04-01', 'Gasto histórico', 10, 102)
            """),
        arguments("ejecución de gasto con apunte de otro titular", "23503", """
            INSERT INTO gastos_recurrentes_ejecuciones (gasto_recurrente_id, periodo, fecha_programada,
              nombre, importe, sobre_id, estado, numero_intentos, fecha_ultimo_intento, fecha_ejecucion, movimiento_id)
            VALUES (101, '2025-04-01', '2025-04-01', 'Cargo ajeno', 10, 101, 'EJECUTADO', 1,
              '2025-04-01 12:00Z', '2025-04-01 12:00Z', 102)
            """),
        arguments("ejecución de ingreso con apunte de otro titular", "23503", """
            INSERT INTO ingresos_recurrentes_ejecuciones (ingreso_recurrente_id, periodo, fecha_programada,
              nombre, importe, estado, numero_intentos, fecha_ultimo_intento, fecha_ejecucion, movimiento_id)
            VALUES (101, '2025-04-01', '2025-04-01', 'Abono ajeno', 10, 'EJECUTADO', 1,
              '2025-04-01 12:00Z', '2025-04-01 12:00Z', 101)
            """),
        arguments("aviso de ejecución de gasto ajena", "23503", aviso("gasto", 103, "103")),
        arguments("aviso de ejecución de ingreso ajena", "23503", aviso("ingreso", 103, "103")),
        arguments("aviso de gasto con intento de otra ejecución propia", "23503", aviso("gasto", 101, "102")),
        arguments("aviso de ingreso con intento de otra ejecución propia", "23503", aviso("ingreso", 101, "102")),
        arguments("asignación negativa", "23514", partida(101, "ASIGNACION", "-10", "NULL")),
        arguments("retirada positiva", "23514", partida(101, "RETIRADA", "10", "NULL")),
        arguments("NaN en una partida", "23514", partida(101, "ASIGNACION", "'NaN'", "NULL")),
        arguments("NaN en un movimiento", "23514", """
            INSERT INTO movimientos (usuario_id, tipo, importe, concepto, fecha)
            VALUES (101, 'INGRESO', 'NaN', 'Abono', '2025-04-01')
            """),
        arguments("NaN en presupuesto mensual", "23514", """
            INSERT INTO sobres (usuario_id, nombre, presupuesto_mensual) VALUES (101, 'Sobre', 'NaN')
            """),
        arguments("NaN en importe asignado del periodo", "23514", """
            INSERT INTO sobres (usuario_id, nombre, periodo_asignacion, importe_asignado_periodo)
            VALUES (101, 'Sobre', '2025-04', 'NaN')
            """),
        arguments("NaN en configuración de ingreso", "23514", """
            INSERT INTO ingresos_recurrentes (usuario_id, nombre, importe, dia_mes, fecha_alta_negocio)
            VALUES (101, 'Ingreso recurrente', 'NaN', 1, '2025-01-01')
            """),
        arguments("NaN en configuración de gasto", "23514", """
            INSERT INTO gastos_recurrentes (usuario_id, sobre_id, nombre, importe, dia_mes, fecha_alta_negocio)
            VALUES (101, 101, 'Gasto recurrente', 'NaN', 1, '2025-01-01')
            """),
        arguments("NaN en ejecución de ingreso", "23514", """
            INSERT INTO ingresos_recurrentes_ejecuciones
              (ingreso_recurrente_id, periodo, fecha_programada, nombre, importe)
            VALUES (101, '2025-04-01', '2025-04-01', 'Ingreso recurrente', 'NaN')
            """),
        arguments("NaN en ejecución de gasto", "23514", """
            INSERT INTO gastos_recurrentes_ejecuciones
              (gasto_recurrente_id, periodo, fecha_programada, nombre, importe, sobre_id)
            VALUES (101, '2025-04-01', '2025-04-01', 'Gasto recurrente', 'NaN', 101)
            """),
        arguments("resultado desconocido en intento de gasto", "23514", """
            INSERT INTO gastos_recurrentes_ejecuciones_intentos (ejecucion_id, fecha_intento, resultado)
            VALUES (101, '2025-01-01 12:00Z', 'DESCONOCIDO')
            """),
        arguments("tipo GASTO para un ingreso recurrente", "23514",
            movimientoRecurrente("ingreso", 101, "GASTO", "NULL")),
        arguments("tipo INGRESO para un gasto recurrente", "23514",
            movimientoRecurrente("gasto", 101, "INGRESO", "101")));
  }

  private static String movimientoRecurrente(String origen, long id, String tipo, String sobre) {
    return """
        INSERT INTO movimientos (usuario_id, sobre_id, tipo, importe, concepto, fecha,
                                 %s_recurrente_id, periodo_recurrente)
        VALUES (101, %s, '%s', 10, 'Apunte recurrente', '2025-05-01', %d, '2025-05-01')
        """.formatted(origen, sobre, tipo, id);
  }

  private static String partida(long sobre, String tipo, String importe, String movimiento) {
    return """
        INSERT INTO movimientos_presupuesto (usuario_id, operacion_id, sobre_id, tipo, importe, fecha, movimiento_id)
        VALUES (101, nextval('operacion_presupuesto_seq'), %d, '%s', %s, '2025-04-01', %s)
        """.formatted(sobre, tipo, importe, movimiento);
  }

  private static String aviso(String familia, long ejecucion, String intento) {
    String tipo = intento.equals("NULL") ? "OBLIGACION_RECURRENTE_REVISION"
        : familia.toUpperCase(Locale.ROOT) + "_RECURRENTE_FALLIDO";
    return """
        INSERT INTO notificaciones (usuario_id, ejecucion_%s_id, intento_%s_id, tipo, titulo, mensaje)
        VALUES (101, %d, %s, '%s', 'Aviso', 'Mensaje')
        """.formatted(familia, familia, ejecucion, intento, tipo);
  }

  @ParameterizedTest(name = "revisión histórica y aviso sin intento de {0}")
  @ValueSource(strings = {"gasto", "ingreso"})
  void permiteRevisionHistoricaIncompletaYAvisoSinIntento(String familia) {
    long ejecucion = jdbc.queryForObject("""
        INSERT INTO %ss_recurrentes_ejecuciones (%s_recurrente_id, periodo, fecha_programada, estado)
        VALUES (101, '2025-04-01', '2025-04-01', 'PENDIENTE_REVISION') RETURNING id
        """.formatted(familia, familia), Long.class);

    assertThat(jdbc.update(aviso(familia, ejecucion, "NULL"))).isEqualTo(1);
    assertThat(jdbc.queryForObject("""
        SELECT count(*) FROM notificaciones WHERE usuario_id = 101 AND ejecucion_%s_id = ?
          AND tipo = 'OBLIGACION_RECURRENTE_REVISION' AND intento_%s_id IS NULL
        """.formatted(familia, familia), Long.class, ejecucion)).isEqualTo(1L);
  }

  @ParameterizedTest(name = "ejecución acreditada con sobre histórico {0}")
  @ValueSource(longs = {103L, 104L})
  void permiteSobreHistoricoDistintoDelVigenteInclusoDesactivado(long sobreHistorico) {
    long apunte = jdbc.queryForObject(movimientoRecurrente("gasto", 101, "GASTO", Long.toString(sobreHistorico))
        + " RETURNING id", Long.class);
    long ejecucion = jdbc.queryForObject("""
        INSERT INTO gastos_recurrentes_ejecuciones (gasto_recurrente_id, periodo, fecha_programada,
          nombre, importe, sobre_id, estado, numero_intentos, fecha_ultimo_intento, fecha_ejecucion, movimiento_id)
        VALUES (101, '2025-05-01', '2025-05-01', 'Apunte recurrente', 10, ?, 'EJECUTADO', 1,
          '2025-05-01 12:00Z', '2025-05-01 12:00Z', ?) RETURNING id
        """, Long.class, sobreHistorico, apunte);

    assertThat(jdbc.queryForObject("""
        SELECT s.activo FROM gastos_recurrentes_ejecuciones e
        JOIN gastos_recurrentes g ON g.id = e.gasto_recurrente_id
        JOIN sobres s ON s.id = e.sobre_id
        WHERE e.id = ? AND e.sobre_id <> g.sobre_id AND e.movimiento_id = ?
        """, Boolean.class, ejecucion, apunte)).isEqualTo(sobreHistorico == SOBRE_HISTORICO);
  }

  @Test
  void permiteCancelacionHistoricaConInstantaneaIncompleta() {
    long id = jdbc.queryForObject("""
        INSERT INTO gastos_recurrentes_ejecuciones
          (gasto_recurrente_id, periodo, fecha_programada, estado, fecha_cancelacion)
        VALUES (101, '2025-04-01', '2025-04-01', 'CANCELADO', '2025-04-02 12:00Z') RETURNING id
        """, Long.class);

    assertThat(jdbc.queryForObject("""
        SELECT nombre IS NULL AND importe IS NULL AND sobre_id IS NULL AND movimiento_id IS NULL
        FROM gastos_recurrentes_ejecuciones WHERE id = ? AND estado = 'CANCELADO'
        """, Boolean.class, id)).isTrue();
  }

  @Test
  void permiteUnAbonoManualEnUnSobre() {
    long id = jdbc.queryForObject("""
        INSERT INTO movimientos (usuario_id, sobre_id, tipo, importe, concepto, fecha)
        VALUES (101, 101, 'INGRESO', 10, 'Abono manual', '2025-04-01') RETURNING id
        """, Long.class);

    assertThat(jdbc.queryForObject("""
        SELECT sobre_id FROM movimientos WHERE id = ? AND ingreso_recurrente_id IS NULL
          AND gasto_recurrente_id IS NULL AND periodo_recurrente IS NULL
        """, Long.class, id)).isEqualTo(SOBRE_VIGENTE);
  }

  @Test
  void conservaAsignacionesYTransferenciasCompensadasAlConvertirGastoEnIngreso() {
    movimientos.crearMovimiento(TITULAR, new MovimientoRequest("Fondos libres", new BigDecimal("20.00"),
        INGRESO, FECHA, null, List.of()));
    movimientos.crearMovimiento(TITULAR, new MovimientoRequest("Fondos del donante", new BigDecimal("100.00"),
        INGRESO, FECHA, SOBRE_HISTORICO, List.of()));
    long id = movimientos.crearMovimiento(TITULAR, new MovimientoRequest("Cargo", new BigDecimal("40.00"),
        GASTO, FECHA, SOBRE_VIGENTE,
        List.of(new CoberturaMovimientoRequest(SOBRE_HISTORICO, new BigDecimal("20.00"))))).id();

    var editado = movimientos.actualizarMovimiento(TITULAR, id,
        new MovimientoRequest("Abono corregido", new BigDecimal("25.00"), INGRESO, FECHA, SOBRE_VIGENTE, null));

    assertThat(editado.id()).isEqualTo(id);
    assertThat(editado.tipo()).isEqualTo(INGRESO);
    assertThat(jdbc.query("""
        SELECT tipo, sobre_id, importe FROM movimientos_presupuesto WHERE movimiento_id = ?
        """, (rs, fila) -> tuple(rs.getString("tipo"), rs.getLong("sobre_id"), rs.getBigDecimal("importe")), id))
        .containsExactlyInAnyOrder(
            tuple("ASIGNACION", SOBRE_VIGENTE, new BigDecimal("20.00")),
            tuple("RETIRADA", SOBRE_VIGENTE, new BigDecimal("-20.00")),
            tuple("TRANSFERENCIA", SOBRE_VIGENTE, new BigDecimal("20.00")),
            tuple("TRANSFERENCIA", SOBRE_VIGENTE, new BigDecimal("-20.00")),
            tuple("TRANSFERENCIA", SOBRE_HISTORICO, new BigDecimal("-20.00")),
            tuple("TRANSFERENCIA", SOBRE_HISTORICO, new BigDecimal("20.00")));
    assertThat(presupuesto.consultarSaldoSobre(TITULAR, SOBRE_VIGENTE)).isEqualByComparingTo("25.00");
    assertThat(presupuesto.consultarSaldoSobre(TITULAR, SOBRE_HISTORICO)).isEqualByComparingTo("100.00");
    assertThat(presupuesto.consultarSaldoSinAsignar(TITULAR)).isEqualByComparingTo("20.00");
  }
}
