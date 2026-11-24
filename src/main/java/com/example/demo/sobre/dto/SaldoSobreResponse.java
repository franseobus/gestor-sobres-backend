
package com.example.demo.sobre.dto;

import java.math.BigDecimal;

public record SaldoSobreResponse(
    Long id,
    String nombre,
    String descripcion,
    String icono,
    String color,
    boolean activo,
    BigDecimal presupuestoMensual,
    BigDecimal gastadoMes,
    BigDecimal saldo,
    BigDecimal consumidoMes,
    BigDecimal totalReferenciaBarra) {}
