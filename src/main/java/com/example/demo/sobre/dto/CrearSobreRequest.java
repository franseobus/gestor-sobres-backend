
package com.example.demo.sobre.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CrearSobreRequest(
    @NotBlank(message = "El nombre es obligatorio")
        @Size(max = 100, message = "El nombre no puede superar los 100 caracteres")
        String nombre,

    @Size(max = 255, message = "La descripción no puede superar los 255 caracteres")
        String descripcion,

    @Size(max = 50, message = "El icono no puede superar los 50 caracteres")
        String icono,

    @Size(max = 50, message = "El color no puede superar los 50 caracteres")
        String color,

    @Digits(
            integer = 10,
            fraction = 2,
            message =
                "La asignación inicial debe tener como máximo 10 dígitos enteros y 2 decimales")
        @DecimalMin(
            value = "0.00",
            inclusive = true,
            message = "La asignación inicial no puede ser negativa")
        BigDecimal importeAsignacionInicial,

    @Digits(
            integer = 10,
            fraction = 2,
            message =
                "El presupuesto mensual debe tener como máximo 10 dígitos enteros y 2 decimales")
        @DecimalMin(
            value = "0.00",
            inclusive = true,
            message = "El presupuesto mensual no puede ser negativo")
        BigDecimal presupuestoMensual,

    @Min(value = 1, message = "La prioridad debe ser 1 (Alta), 2 (Media) o 3 (Baja)")
    @Max(value = 3, message = "La prioridad debe ser 1 (Alta), 2 (Media) o 3 (Baja)")
    Integer prioridad
) {}
