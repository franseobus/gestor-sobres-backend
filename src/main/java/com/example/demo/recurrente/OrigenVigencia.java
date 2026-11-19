package com.example.demo.recurrente;

import java.time.LocalDate;
import java.time.LocalDateTime;

public enum OrigenVigencia {
    ALTA,
    CAMBIO,
    LEGADA;

    public LocalDate inicioAcreditado(LocalDateTime creacion, LocalDate desde) {
        if (creacion == null || (desde == null && this != ALTA)) {
            return null;
        }
        LocalDate inicio = creacion.toLocalDate();
        return desde != null && desde.isAfter(inicio) ? desde : inicio;
    }
}
