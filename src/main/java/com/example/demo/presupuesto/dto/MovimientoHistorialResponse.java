package com.example.demo.presupuesto.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

public record MovimientoHistorialResponse(
    Long id,
    String origen,
    Long operacionId,
    String tipo,
    String concepto,
    BigDecimal importe,
    LocalDate fecha) {}
