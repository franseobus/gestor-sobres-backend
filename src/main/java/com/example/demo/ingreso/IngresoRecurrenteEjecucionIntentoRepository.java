
package com.example.demo.ingreso;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IngresoRecurrenteEjecucionIntentoRepository
        extends JpaRepository<IngresoRecurrenteEjecucionIntento, Long> {

    List<IngresoRecurrenteEjecucionIntento>
            findAllByEjecucion_IdOrderByFechaIntentoAscIdAsc(
                    Long ejecucionId);

    @Query("""
            SELECT i
            FROM IngresoRecurrenteEjecucionIntento i
            JOIN FETCH i.ejecucion e
            WHERE e.ingresoRecurrente.id = :ingresoId
            ORDER BY i.fechaIntento ASC, i.id ASC
            """)
    List<IngresoRecurrenteEjecucionIntento>
            findAllByIngresoRecurrenteIdOrderByFechaIntentoAsc(
                    @Param("ingresoId") Long ingresoId);
}
