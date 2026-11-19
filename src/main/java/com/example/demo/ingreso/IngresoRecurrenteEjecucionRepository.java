
package com.example.demo.ingreso;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface IngresoRecurrenteEjecucionRepository
        extends JpaRepository<IngresoRecurrenteEjecucion, Long> {

    boolean existsByMovimiento_Id(Long id);

    Optional<IngresoRecurrenteEjecucion>
            findByIngresoRecurrente_IdAndPeriodo(
                    Long ingresoRecurrenteId,
                    LocalDate periodo);

    List<IngresoRecurrenteEjecucion>
            findAllByIngresoRecurrente_IdOrderByPeriodoAsc(
                    Long ingresoRecurrenteId);

    @Query("""
            SELECT e.id
            FROM IngresoRecurrenteEjecucion e
            JOIN e.ingresoRecurrente i
            WHERE e.estado = :estado
              AND e.fechaProgramada <= :fecha
              AND (:usuarioId IS NULL OR i.usuario.id = :usuarioId)
            ORDER BY i.fechaCreacion ASC,
                     e.periodo ASC,
                     e.id ASC
            """)
    List<Long> buscarIdsEjecucionesPendientes(
            @Param("usuarioId") Long usuarioId,
            @Param("estado") EstadoIngresoRecurrenteEjecucion estado,
            @Param("fecha") LocalDate fecha);

    @Query("SELECT e.ingresoRecurrente.usuario.id FROM IngresoRecurrenteEjecucion e WHERE e.id = :id")
    Optional<Long> buscarUsuarioId(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT e
            FROM IngresoRecurrenteEjecucion e
            WHERE e.id = :id
            """)
    Optional<IngresoRecurrenteEjecucion> buscarPorIdConBloqueo(
            @Param("id") Long id);
}
