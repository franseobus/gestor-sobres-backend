
package com.example.demo.ingreso.dto;

import java.math.BigDecimal;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ActualizarIngresoRequest(

    @NotBlank(message = "El nombre es obligatorio")
    @Size(max = 100, message = "El nombre no puede superar los 100 caracteres")
    String nombre,

    @NotNull(message = "Se debe introducir un importe")
    @Digits(
        integer = 10,
        fraction = 2,
        message = "El importe debe tener como máximo 10 dígitos enteros y 2 decimales"
    )
    @DecimalMin(
        value = "0.00",
        inclusive = false,
        message = "El importe debe ser mayor que 0"
    )
    BigDecimal importe,

    @NotNull(message = "Debes indicar las reducciones presupuestarias")
    List<@NotNull(message = "La reducción presupuestaria es obligatoria") @Valid ReduccionPresupuestoRequest>
        reduccionesPresupuesto

) {}
