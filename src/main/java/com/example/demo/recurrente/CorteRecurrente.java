package com.example.demo.recurrente;

import java.time.LocalDate;

/** Día exigido por un ciclo programado. Los procesamientos históricos explícitos tienen su propia fecha. */
public record CorteRecurrente(LocalDate fecha) {

    public void validar(LocalDate vigente) {
        if (!fecha.equals(vigente)) {
            throw new CambioDeDia(vigente);
        }
    }

    public static final class CambioDeDia extends RuntimeException {
        private final LocalDate vigente;

        private CambioDeDia(LocalDate vigente) {
            super(null, null, false, false);
            this.vigente = vigente;
        }

        public LocalDate vigente() {
            return vigente;
        }
    }
}
