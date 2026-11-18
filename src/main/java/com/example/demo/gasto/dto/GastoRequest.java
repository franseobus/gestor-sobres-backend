package com.example.demo.gasto.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record GastoRequest(
    @NotBlank(message = "El nombre es obligatorio")
        @Size(max = 100, message = "El nombre no puede superar los 100 caracteres")
        String nombre,
    @NotNull(message = "Se debe introducir un importe")
        @Digits(
            integer = 10,
            fraction = 2,
            message = "El importe debe tener como máximo 10 dígitos enteros y 2 decimales")
        @DecimalMin(value = "0.00", inclusive = false, message = "El importe debe ser mayor que 0")
        BigDecimal importe,
    @NotNull(message = "El día del mes es obligatorio")
        @Min(value = 1, message = "El día debe ser como mínimo 1")
        @Max(value = 31, message = "El día no puede superar 31")
        Short diaMes,
    @NotNull(message = "Se debe seleccionar un sobre")
        @Positive(message = "El ID del sobre debe ser positivo")
        Long sobreId) {}
