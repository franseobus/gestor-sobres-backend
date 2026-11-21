
package com.example.demo.exception;

import java.math.BigDecimal;
import java.util.List;

public record CoberturaInsuficienteResponse(
    String tipo,
    String mensaje,
    BigDecimal importeGasto,
    BigDecimal saldoSobre,
    BigDecimal saldoSinAsignar,
    BigDecimal importePendiente,
    List<SobreDisponibleCoberturaResponse> sobresDisponibles,
    int status,
    String codigo
) {}
