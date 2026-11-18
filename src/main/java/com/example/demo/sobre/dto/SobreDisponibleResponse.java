package com.example.demo.sobre.dto;

import java.math.BigDecimal;

public record SobreDisponibleResponse(Long sobreId, String nombre, BigDecimal saldoDisponible) {}
