
package com.example.demo.movimiento.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.example.demo.movimiento.TipoMovimiento;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record MovimientoRequest(
    @NotBlank(message = "El concepto es obligatorio")
        @Size(max = 255, message = "El concepto no puede superar los 255 caracteres")
        String concepto,

    @NotNull(message = "Se debe introducir un importe")
        @Digits(
            integer = 10,
            fraction = 2,
            message = "El importe debe tener como máximo 10 dígitos enteros y 2 decimales")
        @DecimalMin(value = "0.00", inclusive = false, message = "El importe debe ser mayor que 0")
        BigDecimal importe,

    @NotNull(message = "El tipo de movimiento es obligatorio")
        TipoMovimiento tipo,

    @NotNull(message = "La fecha es obligatoria")
        LocalDate fecha,

    @Positive(message = "El ID del sobre debe ser positivo")
        Long sobreId,

    List<@NotNull(message = "La cobertura es obligatoria") @Valid CoberturaMovimientoRequest> coberturas) {}
