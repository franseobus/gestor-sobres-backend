
package com.example.demo.gasto;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface GastoRecurrenteEjecucionIntentoRepository
        extends JpaRepository<GastoRecurrenteEjecucionIntento, Long> {

    List<GastoRecurrenteEjecucionIntento>
            findAllByEjecucion_IdOrderByFechaIntentoAscIdAsc(Long ejecucionId);

    long countByEjecucion_IdAndResultado(Long ejecucionId, ResultadoGastoRecurrenteIntento resultado);

    @Query("""
            SELECT i
            FROM GastoRecurrenteEjecucionIntento i
            JOIN FETCH i.ejecucion e
            WHERE e.gastoRecurrente.id = :gastoId
            ORDER BY i.fechaIntento ASC, i.id ASC
            """)
    List<GastoRecurrenteEjecucionIntento>
            findAllByGastoRecurrenteIdOrderByFechaIntentoAsc(
                    @Param("gastoId") Long gastoId);
}
