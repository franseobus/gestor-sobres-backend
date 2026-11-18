package com.example.demo.movimiento.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import com.example.demo.movimiento.TipoMovimiento;

public record MovimientoResponse(
    Long id,
    TipoMovimiento tipo,
    String concepto,
    BigDecimal importe,
    LocalDate fecha,
    Long sobreId,
    String sobreNombre,
    LocalDateTime fechaCreacion) {}
