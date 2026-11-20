package com.example.demo.movimiento;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MovimientoRepository extends JpaRepository<Movimiento, Long> {

    List<Movimiento> findAllByUsuario_IdOrderByFechaAsc(Long usuarioId);

    List<Movimiento> findAllByUsuario_IdAndSobre_IdOrderByFechaAsc(
            Long usuarioId, Long sobreId);

    List<Movimiento> findAllByUsuario_IdAndSobre_IdIsNullOrderByFechaAsc(
            Long usuarioId);

    Optional<Movimiento> findByIdAndUsuario_Id(Long id, Long usuarioId);

    @Query("""
            SELECT COALESCE(
                SUM(
                    CASE
                        WHEN m.tipo = :tipoIngreso THEN m.importe
                        WHEN m.tipo = :tipoGasto THEN -m.importe
                        ELSE 0
                    END
                ), 0
            )
            FROM Movimiento m
            WHERE m.usuario.id = :usuarioId
            """)
    BigDecimal calcularSaldoReal(
            @Param("usuarioId") Long usuarioId,
            @Param("tipoIngreso") TipoMovimiento tipoIngreso,
            @Param("tipoGasto") TipoMovimiento tipoGasto);

    boolean existsByIngresoRecurrente_IdAndPeriodoRecurrente(
            Long ingresoRecurrenteId,
            LocalDate periodoRecurrente);

    boolean existsByGastoRecurrente_IdAndPeriodoRecurrente(
            Long gastoRecurrenteId,
            LocalDate periodoRecurrente);

    Optional<Movimiento> findByGastoRecurrente_IdAndPeriodoRecurrente(
            Long gastoRecurrenteId,
            LocalDate periodoRecurrente);
    
    Optional<Movimiento> findByIngresoRecurrente_IdAndPeriodoRecurrente(
            Long ingresoRecurrenteId,
            LocalDate periodoRecurrente);
}

