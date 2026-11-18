
package com.example.demo.ingreso.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record ReduccionPresupuestoRequest(

    @NotNull(message = "Debes indicar el sobre")
    @Positive(message = "El identificador del sobre debe ser positivo")
    Long sobreId,

    @NotNull(message = "Debes indicar el importe de la reducción")
    @Digits(
        integer = 10,
        fraction = 2,
        message = "La reducción debe tener como máximo 10 dígitos enteros y 2 decimales"
    )
    @DecimalMin(
        value = "0.00",
        inclusive = false,
        message = "La reducción debe ser mayor que 0"
    )
    BigDecimal importe

) {}
