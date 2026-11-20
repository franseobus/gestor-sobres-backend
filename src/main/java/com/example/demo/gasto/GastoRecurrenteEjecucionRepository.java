
package com.example.demo.gasto;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.demo.recurrente.ClaveObligacion;

import jakarta.persistence.LockModeType;

public interface GastoRecurrenteEjecucionRepository
        extends JpaRepository<GastoRecurrenteEjecucion, Long> {

    @Query("""
            SELECT new com.example.demo.recurrente.ClaveObligacion(c.id, e.periodo)
            FROM GastoRecurrenteEjecucion e JOIN e.gastoRecurrente c
            WHERE c.usuario.id = :usuarioId AND c.activo = true AND e.periodo BETWEEN :desde AND :hasta
            """)
    List<ClaveObligacion> buscarClavesActivasDelUsuario(Long usuarioId, LocalDate desde, LocalDate hasta);

    @Query("""
            SELECT new com.example.demo.recurrente.ClaveObligacion(e.gastoRecurrente.id, e.periodo)
            FROM GastoRecurrenteEjecucion e
            WHERE e.gastoRecurrente.id = :configuracionId AND e.periodo BETWEEN :desde AND :hasta
            """)
    List<ClaveObligacion> buscarClavesDeConfiguracion(Long configuracionId, LocalDate desde, LocalDate hasta);

    boolean existsByMovimiento_Id(Long id);

    Optional<GastoRecurrenteEjecucion>
            findByGastoRecurrente_IdAndPeriodo(
                    Long gastoRecurrenteId,
                    LocalDate periodo);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<GastoRecurrenteEjecucion>
            findAllBySobre_IdAndGastoRecurrente_Usuario_IdAndEstadoIn(
                    Long sobreId,
                    Long usuarioId,
                    List<EstadoGastoRecurrenteEjecucion> estados);

    List<GastoRecurrenteEjecucion>
    findAllByGastoRecurrente_IdOrderByPeriodoAsc(Long gastoRecurrenteId);
    
    @Query("""
            SELECT e.id
            FROM GastoRecurrenteEjecucion e
            JOIN e.gastoRecurrente g
            LEFT JOIN e.sobre s
            WHERE e.estado = :estado
              AND e.fechaProgramada <= :fecha
              AND (:usuarioId IS NULL OR g.usuario.id = :usuarioId)
            ORDER BY COALESCE(s.prioridad, 2) ASC,
                     g.fechaCreacion ASC,
                     e.importe DESC,
                     g.id ASC
            """)
    List<Long> buscarIdsEjecucionesPendientes(
            @Param("usuarioId") Long usuarioId,
            @Param("estado") EstadoGastoRecurrenteEjecucion estado,
            @Param("fecha") LocalDate fecha);

    @Query("SELECT e.gastoRecurrente.usuario.id FROM GastoRecurrenteEjecucion e WHERE e.id = :id")
    Optional<Long> buscarUsuarioId(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT e
            FROM GastoRecurrenteEjecucion e
            WHERE e.id = :id
            """)
    Optional<GastoRecurrenteEjecucion> buscarPorIdConBloqueo(
            @Param("id") Long id);
}

