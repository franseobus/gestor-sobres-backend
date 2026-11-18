package com.example.demo.presupuesto.dto;

import java.math.BigDecimal;

public record SaldoPresupuestoResponse(Long sobreId, String sobreNombre, BigDecimal saldo) {}
