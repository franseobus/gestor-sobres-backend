package com.example.demo.gasto.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

public record GastoResponse(
    Long id,
    String nombre,
    BigDecimal importe,
    Short diaMes,
    Long sobreId,
    String sobreNombre,
    boolean activo,
    LocalDate ultimaEjecucion,
    LocalDateTime fechaCreacion) {}
