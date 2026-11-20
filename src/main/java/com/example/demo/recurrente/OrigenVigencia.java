package com.example.demo.recurrente;

import java.time.LocalDate;

public enum OrigenVigencia {
    ALTA,
    CAMBIO,
    LEGADA;

    public LocalDate inicioAcreditado(LocalDate alta, LocalDate desde) {
        if (alta == null || (desde == null && this != ALTA)) {
            return null;
        }
        return desde != null && desde.isAfter(alta) ? desde : alta;
    }
}
