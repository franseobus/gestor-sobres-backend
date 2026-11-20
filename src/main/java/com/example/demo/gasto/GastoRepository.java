
package com.example.demo.gasto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface GastoRepository extends JpaRepository<GastoRecurrente, Long> {

    List<GastoRecurrente>
            findAllByUsuario_IdOrderByFechaCreacionAsc(Long usuarioId);

    @EntityGraph(attributePaths = "sobre")
    List<GastoRecurrente>
            findAllByUsuario_IdAndActivoTrueOrderByFechaCreacionAsc(
                    Long usuarioId);

    List<GastoRecurrente>
            findAllByUsuario_IdAndSobre_IdAndActivoTrueOrderByFechaCreacionAsc(
                    Long usuarioId,
                    Long sobreId);

    @Query("""
            SELECT COALESCE(SUM(g.importe), 0)
            FROM GastoRecurrente g
            WHERE g.usuario.id = :usuarioId AND g.sobre.id = :sobreId AND g.activo = true
              AND (:excluirId IS NULL OR g.id <> :excluirId)
            """)
    BigDecimal sumarGastosActivos(Long usuarioId, Long sobreId, Long excluirId);

    boolean existsByIdAndUsuario_Id(Long id, Long usuarioId);

    Optional<GastoRecurrente>
            findByIdAndUsuario_IdAndActivoTrue(Long id, Long usuarioId);

    // btrim usa los puntos de código de Character.isWhitespace en Java 25.
    // El aviso de V15 conserva el descarte histórico sin comparar fechas locales de relojes distintos.
    @Query(value = """
            SELECT g.id AS "gastoId", CAST(MAX(m.fecha_creacion) AT TIME ZONE 'Europe/Madrid' AS date) AS fecha
            FROM gastos_recurrentes g
            JOIN gastos_recurrentes_ejecuciones e ON e.gasto_recurrente_id = g.id
            JOIN movimientos m ON m.id = e.movimiento_id
            JOIN sobres s ON s.id = e.sobre_id
            WHERE g.usuario_id = :usuarioId AND g.id IN (:gastoIds)
              AND e.estado = 'EJECUTADO'
              AND m.usuario_id = g.usuario_id AND s.usuario_id = g.usuario_id
              AND m.tipo = 'GASTO' AND m.ingreso_recurrente_id IS NULL
              AND m.gasto_recurrente_id = g.id AND m.periodo_recurrente = e.periodo
              AND m.sobre_id = e.sobre_id
              AND m.importe = e.importe AND m.concepto = e.nombre
              AND btrim(e.nombre, U&'\\0009\\000A\\000B\\000C\\000D\\001C\\001D\\001E\\001F\\0020\\1680'
                               || U&'\\2000\\2001\\2002\\2003\\2004\\2005\\2006\\2008\\2009\\200A\\2028\\2029\\205F\\3000') <> ''
              AND e.fecha_programada >= g.fecha_alta_negocio
              AND e.periodo = CAST(date_trunc('month', CAST(e.fecha_programada AS timestamp without time zone)) AS date)
              AND m.fecha >= e.fecha_programada
              AND NOT EXISTS (
                  SELECT 1
                  FROM notificaciones n
                  WHERE n.ejecucion_gasto_id = e.id AND n.tipo = 'OBLIGACION_RECURRENTE_REVISION')
            GROUP BY g.id
            """, nativeQuery = true)
    List<FechaUltimoCargo> buscarFechasUltimoCargo(
            @Param("usuarioId") Long usuarioId,
            @Param("gastoIds") List<Long> gastoIds);

    interface FechaUltimoCargo {
        Long getGastoId();
        LocalDate getFecha();
    }

    @Query("SELECT DISTINCT g.usuario.id FROM GastoRecurrente g WHERE g.activo = true ORDER BY g.usuario.id")
    List<Long> buscarUsuariosConGastosActivos();

    @Query("""
            SELECT g
            FROM GastoRecurrente g
            JOIN FETCH g.sobre s
            WHERE g.activo = true AND g.usuario.id = :usuarioId
            ORDER BY s.prioridad ASC,
                     g.fechaCreacion ASC,
                     g.importe DESC,
                     g.id ASC
            """)
    List<GastoRecurrente> buscarGastosActivosOrdenados(@Param("usuarioId") Long usuarioId);
}
