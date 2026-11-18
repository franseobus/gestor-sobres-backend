package com.example.demo.ingreso.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record IngresoResponse(
    Long id,
    String nombre,
    BigDecimal importe,
    Short diaMes,
    boolean activo,
    LocalDateTime fechaCreacion) {}
