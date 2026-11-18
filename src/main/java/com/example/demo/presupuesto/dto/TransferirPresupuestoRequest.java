package com.example.demo.presupuesto.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record TransferirPresupuestoRequest(
    @NotNull @Positive Long sobreOrigenId,
    @NotNull @Positive Long sobreDestinoId,
    @NotNull @Digits(integer = 10, fraction = 2) @DecimalMin(value = "0.00", inclusive = false)
        BigDecimal importe,
    @Size(max = 200) String concepto) {}
