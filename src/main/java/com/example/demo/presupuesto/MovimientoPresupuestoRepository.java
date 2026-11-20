
package com.example.demo.presupuesto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.demo.presupuesto.dto.MovimientoHistorialProyeccion;

public interface MovimientoPresupuestoRepository
    extends JpaRepository<MovimientoPresupuesto, Long> {

  List<MovimientoPresupuesto> findAllByUsuario_IdOrderByFechaDescIdDesc(Long usuarioId);

  // Recupera todas las operaciones de presupuesto vinculadas a un movimiento económico.
  @EntityGraph(attributePaths = "sobre")
  List<MovimientoPresupuesto> findAllByMovimiento_IdOrderByIdDesc(Long movimientoId);

  @Query(value = """
      SELECT COALESCE((
          SELECT SUM(CASE m.tipo WHEN 'INGRESO' THEN m.importe WHEN 'GASTO' THEN -m.importe ELSE 0 END)
          FROM movimientos m WHERE m.usuario_id = s.usuario_id AND m.sobre_id = s.id
      ), 0) + COALESCE((
          SELECT SUM(mp.importe)
          FROM movimientos_presupuesto mp WHERE mp.usuario_id = s.usuario_id AND mp.sobre_id = s.id
      ), 0)
      FROM sobres s WHERE s.usuario_id = :usuarioId AND s.id = :sobreId
      """, nativeQuery = true)
  Optional<BigDecimal> buscarSaldoSobre(Long usuarioId, Long sobreId);

  @Query(value = """
      SELECT COALESCE((
          SELECT SUM(CASE m.tipo WHEN 'INGRESO' THEN m.importe WHEN 'GASTO' THEN -m.importe ELSE 0 END)
          FROM movimientos m
          WHERE m.usuario_id = :usuarioId AND NOT EXISTS (
              SELECT 1 FROM sobres s WHERE s.id = m.sobre_id AND s.usuario_id = :usuarioId)
      ), 0) - COALESCE((
          SELECT SUM(p.saldo)
          FROM (
              SELECT sobre_id, SUM(importe) AS saldo
              FROM movimientos_presupuesto WHERE usuario_id = :usuarioId GROUP BY sobre_id
          ) p
          JOIN sobres s ON s.id = p.sobre_id AND s.usuario_id = :usuarioId
      ), 0)
      FROM usuarios u WHERE u.id = :usuarioId
      """, nativeQuery = true)
  Optional<BigDecimal> buscarSaldoSinAsignar(Long usuarioId);

  @Query(value = """
      WITH financieros AS (
          SELECT m.sobre_id,
                 SUM(CASE m.tipo WHEN 'INGRESO' THEN m.importe WHEN 'GASTO' THEN -m.importe ELSE 0 END) AS saldo
          FROM movimientos m WHERE m.usuario_id = :usuarioId GROUP BY m.sobre_id
      ), presupuestarios AS (
          SELECT sobre_id, SUM(importe) AS saldo
          FROM movimientos_presupuesto WHERE usuario_id = :usuarioId GROUP BY sobre_id
      ), total AS (
          SELECT COALESCE(SUM(saldo), 0) AS saldo FROM financieros
      )
      SELECT s.id AS "sobreId", COALESCE(f.saldo, 0) + COALESCE(p.saldo, 0) AS saldo, total.saldo AS "saldoTotal"
      FROM usuarios u CROSS JOIN total
      LEFT JOIN sobres s ON s.usuario_id = u.id
      LEFT JOIN financieros f ON f.sobre_id = s.id
      LEFT JOIN presupuestarios p ON p.sobre_id = s.id
      WHERE u.id = :usuarioId
      """, nativeQuery = true)
  List<SaldoSobre> buscarSaldos(Long usuarioId);

  interface SaldoSobre {
    Long getSobreId();
    BigDecimal getSaldo();
    BigDecimal getSaldoTotal();
  }

  @Query(value = """
      WITH financieros AS (
          SELECT m.sobre_id,
                 SUM(CASE m.tipo WHEN 'INGRESO' THEN m.importe WHEN 'GASTO' THEN -m.importe ELSE 0 END) AS saldo,
                 SUM(m.importe) FILTER (WHERE m.tipo = 'GASTO' AND m.fecha >= :desde AND m.fecha < :hasta) AS gastado
          FROM movimientos m WHERE m.usuario_id = :usuarioId GROUP BY m.sobre_id
      ), presupuestarios AS (
          SELECT sobre_id, SUM(importe) AS saldo,
                 SUM(importe) FILTER (WHERE importe < 0 AND fecha >= :desde AND fecha < :hasta) AS salidas
          FROM movimientos_presupuesto WHERE usuario_id = :usuarioId GROUP BY sobre_id
      ), total AS (
          SELECT COALESCE(SUM(saldo), 0) AS saldo FROM financieros
      )
      SELECT s.id AS "sobreId", s.nombre, s.descripcion, s.icono, s.color, s.presupuesto_mensual AS "presupuestoMensual",
             COALESCE(f.saldo, 0) + COALESCE(p.saldo, 0) AS saldo, total.saldo AS "saldoTotal",
             COALESCE(f.gastado, 0) AS gastado, COALESCE(p.salidas, 0) AS salidas
      FROM usuarios u CROSS JOIN total
      LEFT JOIN sobres s ON s.usuario_id = u.id
      LEFT JOIN financieros f ON f.sobre_id = s.id
      LEFT JOIN presupuestarios p ON p.sobre_id = s.id
      WHERE u.id = :usuarioId ORDER BY s.id
      """, nativeQuery = true)
  List<FilaResumen> buscarResumen(Long usuarioId, LocalDate desde, LocalDate hasta);

  interface FilaResumen extends SaldoSobre {
    String getNombre();
    String getDescripcion();
    String getIcono();
    String getColor();
    BigDecimal getPresupuestoMensual();
    BigDecimal getGastado();
    BigDecimal getSalidas();
  }

  // El neto se calcula por movimiento y sobre antes de seleccionar los importes positivos.
  String DESTINADO_POR_SOBRE = """
      SELECT destinado.sobre_id, SUM(destinado.importe) AS importe
      FROM (
          SELECT m.sobre_id, m.importe
          FROM movimientos m
          WHERE m.usuario_id = :usuarioId AND m.sobre_id IS NOT NULL
            AND m.tipo = 'INGRESO' AND m.fecha >= :desde AND m.fecha < :hasta

          UNION ALL

          SELECT mp.sobre_id, mp.importe
          FROM movimientos_presupuesto mp
          WHERE mp.usuario_id = :usuarioId AND mp.movimiento_id IS NULL AND mp.importe > 0
            AND mp.tipo IN ('ASIGNACION', 'TRANSFERENCIA')
            AND mp.fecha >= :desde AND mp.fecha < :hasta

          UNION ALL

          SELECT mp.sobre_id, SUM(mp.importe) AS importe
          FROM movimientos_presupuesto mp
          JOIN movimientos m ON m.id = mp.movimiento_id AND m.usuario_id = mp.usuario_id
          WHERE mp.usuario_id = :usuarioId
            AND m.tipo = 'GASTO' AND m.fecha >= :desde AND m.fecha < :hasta
          GROUP BY mp.sobre_id, mp.movimiento_id
          HAVING SUM(mp.importe) > 0
      ) destinado
      GROUP BY destinado.sobre_id
      """;

  @Query(value = "SELECT sobre_id AS \"sobreId\", importe FROM (" + DESTINADO_POR_SOBRE + ") importes",
      nativeQuery = true)
  List<ImporteDestinado> buscarImportesDestinados(Long usuarioId, LocalDate desde, LocalDate hasta);

  @Query(value = "SELECT COALESCE((SELECT importe FROM (" + DESTINADO_POR_SOBRE
      + ") importes WHERE sobre_id = :sobreId), 0)", nativeQuery = true)
  BigDecimal calcularImporteDestinadoAlSobre(Long usuarioId, Long sobreId, LocalDate desde, LocalDate hasta);

  interface ImporteDestinado {
    Long getSobreId();
    BigDecimal getImporte();
  }

  @Query(value = "SELECT nextval('operacion_presupuesto_seq')", nativeQuery = true)
  Long siguienteOperacionId();

  @Query(
      value =
          """
		        SELECT
		            m.id AS id,
		            'MOVIMIENTO' AS origen,
		            NULL::BIGINT AS operacion_id,
		            m.tipo AS tipo,
		            m.concepto AS concepto,
		            CASE
		                WHEN m.tipo = 'GASTO' THEN -m.importe
		                ELSE m.importe
		            END AS importe,
		            m.fecha AS fecha,
		            m.fecha_creacion AS fecha_creacion
		        FROM movimientos m
		        WHERE m.usuario_id = :usuarioId
		          AND m.sobre_id = :sobreId

		        UNION ALL

		        SELECT
		            mp.id AS id,
		            'PRESUPUESTO' AS origen,
		            mp.operacion_id AS operacion_id,
		            mp.tipo AS tipo,
		            mp.concepto AS concepto,
		            mp.importe AS importe,
		            mp.fecha AS fecha,
		            NULL::TIMESTAMPTZ AS fecha_creacion
		        FROM movimientos_presupuesto mp
		        WHERE mp.usuario_id = :usuarioId
		          AND mp.sobre_id = :sobreId

		        ORDER BY fecha DESC, id DESC, origen ASC
		        """,
      countQuery =
          """
		        SELECT
		            (SELECT COUNT(*)
		             FROM movimientos m
		             WHERE m.usuario_id = :usuarioId
		               AND m.sobre_id = :sobreId)
		            +
		            (SELECT COUNT(*)
		             FROM movimientos_presupuesto mp
		             WHERE mp.usuario_id = :usuarioId
		               AND mp.sobre_id = :sobreId)
		        """,
      nativeQuery = true)
  Page<MovimientoHistorialProyeccion> consultarHistorialSobre(
      @Param("usuarioId") Long usuarioId, @Param("sobreId") Long sobreId, Pageable pageable);

}
