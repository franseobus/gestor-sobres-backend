
package com.example.demo.presupuesto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.demo.presupuesto.dto.MovimientoHistorialProyeccion;

public interface MovimientoPresupuestoRepository
    extends JpaRepository<MovimientoPresupuesto, Long> {

  List<MovimientoPresupuesto> findAllByUsuario_IdOrderByFechaDescIdDesc(Long usuarioId);

  // Recupera todas las operaciones de presupuesto vinculadas a un movimiento económico.
  List<MovimientoPresupuesto> findAllByMovimiento_IdOrderByIdAsc(Long movimientoId);

  @Query(
      """
        SELECT COALESCE(SUM(mp.importe), 0)
        FROM MovimientoPresupuesto mp
        WHERE mp.usuario.id = :usuarioId
          AND mp.sobre.id = :sobreId
        """)
  BigDecimal calcularMovimientosPresupuestoSobre(
      @Param("usuarioId") Long usuarioId, @Param("sobreId") Long sobreId);

  @Query(
      """
        SELECT COALESCE(SUM(mp.importe), 0)
        FROM MovimientoPresupuesto mp
        WHERE mp.usuario.id = :usuarioId
        """)
  BigDecimal calcularTotalMovimientosPresupuesto(@Param("usuarioId") Long usuarioId);

  // Las coberturas se imputan por su efecto neto y la fecha vigente de su movimiento.
  @Query(value = """
      SELECT COALESCE(SUM(destinado.importe), 0)
      FROM (
          SELECT m.importe
          FROM movimientos m
          WHERE m.usuario_id = :usuarioId AND m.sobre_id = :sobreId
            AND m.tipo = 'INGRESO' AND m.fecha >= :desde AND m.fecha < :hasta

          UNION ALL

          SELECT mp.importe
          FROM movimientos_presupuesto mp
          WHERE mp.usuario_id = :usuarioId AND mp.sobre_id = :sobreId
            AND mp.movimiento_id IS NULL AND mp.importe > 0
            AND mp.tipo IN ('ASIGNACION', 'TRANSFERENCIA')
            AND mp.fecha >= :desde AND mp.fecha < :hasta

          UNION ALL

          SELECT SUM(mp.importe) AS importe
          FROM movimientos_presupuesto mp
          JOIN movimientos m ON m.id = mp.movimiento_id AND m.usuario_id = mp.usuario_id
          WHERE mp.usuario_id = :usuarioId AND mp.sobre_id = :sobreId
            AND m.tipo = 'GASTO' AND m.fecha >= :desde AND m.fecha < :hasta
          GROUP BY mp.movimiento_id
          HAVING SUM(mp.importe) > 0
      ) destinado
      """, nativeQuery = true)
  BigDecimal calcularImporteDestinadoAlSobre(
      @Param("usuarioId") Long usuarioId, @Param("sobreId") Long sobreId,
      @Param("desde") LocalDate desde, @Param("hasta") LocalDate hasta);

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
		            NULL::TIMESTAMP AS fecha_creacion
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

  @Query(
      """
		    SELECT COALESCE(SUM(mp.importe), 0)
		    FROM MovimientoPresupuesto mp
		    WHERE mp.usuario.id = :usuarioId
		      AND mp.sobre.id = :sobreId
		      AND mp.importe < 0
		      AND mp.fecha >= :desde
		      AND mp.fecha < :hasta
		    """)
  BigDecimal calcularSalidasPresupuestoSobrePeriodo(
      @Param("usuarioId") Long usuarioId,
      @Param("sobreId") Long sobreId,
      @Param("desde") LocalDate desde,
      @Param("hasta") LocalDate hasta);

  List<MovimientoPresupuesto> findAllByMovimiento_IdAndUsuario_IdOrderByIdDesc(
		    Long movimientoId, Long usuarioId);
}
