
package com.example.demo.exception;

import java.math.BigDecimal;
import java.util.List;

public class CoberturaInsuficienteException extends RuntimeException {

    public static final String MENSAJE = "No hay saldo suficiente para realizar este gasto.";

    private final BigDecimal importeGasto;
    private final BigDecimal saldoSobre;
    private final BigDecimal saldoSinAsignar;
    private final BigDecimal importePendiente;
    private final List<SobreDisponibleCoberturaResponse> sobresDisponibles;

    public CoberturaInsuficienteException(
            BigDecimal importeGasto,
            BigDecimal saldoSobre,
            BigDecimal saldoSinAsignar,
            BigDecimal importePendiente,
            List<SobreDisponibleCoberturaResponse> sobresDisponibles) {

        super(MENSAJE);

        this.importeGasto = importeGasto;
        this.saldoSobre = saldoSobre;
        this.saldoSinAsignar = saldoSinAsignar;
        this.importePendiente = importePendiente;
        this.sobresDisponibles = List.copyOf(sobresDisponibles);
    }

    public BigDecimal getImporteGasto() {
        return importeGasto;
    }

    public BigDecimal getSaldoSobre() {
        return saldoSobre;
    }

    public BigDecimal getSaldoSinAsignar() {
        return saldoSinAsignar;
    }

    public BigDecimal getImportePendiente() {
        return importePendiente;
    }

    public List<SobreDisponibleCoberturaResponse> getSobresDisponibles() {
        return sobresDisponibles;
    }
}
