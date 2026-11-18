package com.example.demo.movimiento.dto;

import java.math.BigDecimal;
import java.util.List;

import com.example.demo.sobre.dto.SobreDisponibleResponse;

public record ComprobarGastoResponse(
    BigDecimal saldoActual,
    BigDecimal importeGasto,
    BigDecimal deficit,
    BigDecimal dineroSinAsignar,
    List<SobreDisponibleResponse> sobresDisponibles,
    boolean requiereCobertura) {}
