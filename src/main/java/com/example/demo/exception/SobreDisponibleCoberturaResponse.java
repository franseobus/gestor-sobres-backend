package com.example.demo.exception;

import java.math.BigDecimal;

public record SobreDisponibleCoberturaResponse(
    Long sobreId,
    String nombre,
    BigDecimal saldoDisponible
) {}
