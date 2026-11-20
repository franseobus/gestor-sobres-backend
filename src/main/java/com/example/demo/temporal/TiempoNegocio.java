package com.example.demo.temporal;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

import org.springframework.stereotype.Component;

@Component
public class TiempoNegocio {

    public static final String ZONA = "Europe/Madrid";
    private static final ZoneId MADRID = ZoneId.of(ZONA);

    private final Clock reloj;

    public TiempoNegocio(Clock reloj) {
        this.reloj = reloj;
    }

    /** Ajusta las marcas de persistencia a la precisión de PostgreSQL sin adelantar el instante. */
    public Instant instante() {
        return reloj.instant().truncatedTo(ChronoUnit.MICROS);
    }

    public LocalDate hoy() {
        return referencia().fecha();
    }

    public Referencia referencia() {
        Instant instante = instante();
        return new Referencia(instante, instante.atZone(MADRID).toLocalDate());
    }

    public static LocalDateTime horaMadrid(Instant instante) {
        return instante == null ? null : LocalDateTime.ofInstant(instante, MADRID);
    }

    public record Referencia(Instant instante, LocalDate fecha) {}
}
