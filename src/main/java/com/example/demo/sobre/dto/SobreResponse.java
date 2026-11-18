package com.example.demo.sobre.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record SobreResponse(
    Long id,
    String nombre,
    String descripcion,
    String icono,
    String color,
    BigDecimal presupuestoMensual,
    Integer prioridad,
    boolean activo,
    LocalDateTime fechaCreacion) {}
