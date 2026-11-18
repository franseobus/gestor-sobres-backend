package com.example.demo.movimiento.dto;

import com.example.demo.movimiento.CoberturaGasto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record ConfirmarGastoRequest(
    @NotNull @Valid MovimientoRequest movimiento,
    @NotNull CoberturaGasto cobertura,
    @Positive Long sobreOrigenId) {}
