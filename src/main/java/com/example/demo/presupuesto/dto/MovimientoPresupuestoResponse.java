package com.example.demo.presupuesto.dto;

import com.example.demo.presupuesto.TipoMovimientoPresupuesto;

import java.math.BigDecimal;
import java.time.LocalDate;

public record MovimientoPresupuestoResponse(
    Long id,
    Long operacionId,
    TipoMovimientoPresupuesto tipo,
    BigDecimal importe,
    String concepto,
    LocalDate fecha,
    Long sobreId) {}
