
package com.example.demo.usuario.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

public record ActualizarAsignacionMensualRequest(

    @NotNull(message = "La asignación mensual es obligatoria")
    @Digits(
        integer = 10,
        fraction = 2,
        message = "La asignación mensual admite hasta 10 enteros y 2 decimales"
    )
    @DecimalMin(
        value = "0.01",
        message = "La asignación mensual debe ser mayor que cero"
    )
    BigDecimal asignacionMensual

) {}
