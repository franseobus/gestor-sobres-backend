
package com.example.demo.movimiento.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record CoberturaMovimientoRequest(

    @NotNull(message = "El ID del sobre de origen es obligatorio")
    @Positive(message = "El ID del sobre de origen debe ser positivo")
    Long sobreOrigenId,

    @NotNull(message = "El importe de cobertura es obligatorio")
    @Digits(
        integer = 10,
        fraction = 2,
        message = "El importe debe tener como máximo 10 dígitos enteros y 2 decimales")
    @DecimalMin(
        value = "0.00",
        inclusive = false,
        message = "El importe de cobertura debe ser mayor que 0")
    BigDecimal importe) {}
