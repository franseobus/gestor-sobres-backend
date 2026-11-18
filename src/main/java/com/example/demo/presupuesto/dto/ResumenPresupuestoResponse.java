package com.example.demo.presupuesto.dto;

import java.math.BigDecimal;
import java.util.List;

import com.example.demo.sobre.dto.SaldoSobreResponse;

public record ResumenPresupuestoResponse(
    BigDecimal saldoTotal, BigDecimal saldoSinAsignar, List<SaldoSobreResponse> sobres) {}
