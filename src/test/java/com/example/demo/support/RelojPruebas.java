package com.example.demo.support;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.function.Supplier;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import com.example.demo.temporal.TiempoNegocio;

public final class RelojPruebas extends Clock {

    public static final ZoneId MADRID = ZoneId.of(TiempoNegocio.ZONA);

    private final ThreadLocal<Supplier<Instant>> referencia;

    private final ZoneId zona;

    private RelojPruebas(ZoneId zona, ThreadLocal<Supplier<Instant>> referencia) {
        this.zona = zona;
        this.referencia = referencia;
    }

    public Alcance fijar(Instant instante) {
        return usar(() -> instante);
    }

    public Alcance usar(Supplier<Instant> actual) {
        var anterior = referencia.get();
        referencia.set(actual);
        return () -> {
            if (anterior == null) {
                referencia.remove();
            } else {
                referencia.set(anterior);
            }
        };
    }

    public static OffsetDateTime marcaMadrid(LocalDateTime hora) {
        return hora.atZone(MADRID).toOffsetDateTime();
    }

    @Override
    public Instant instant() {
        var actual = referencia.get();
        return actual == null ? Instant.now() : actual.get();
    }

    @Override
    public ZoneId getZone() {
        return zona;
    }

    @Override
    public Clock withZone(ZoneId zona) {
        return new RelojPruebas(zona, referencia);
    }

    @FunctionalInterface
    public interface Alcance extends AutoCloseable {
        @Override
        void close();
    }

    @TestConfiguration(proxyBeanMethods = false)
    public static class Configuracion {
        @Bean
        @Primary
        RelojPruebas relojPruebas() {
            return new RelojPruebas(ZoneOffset.UTC, new ThreadLocal<>());
        }
    }
}
