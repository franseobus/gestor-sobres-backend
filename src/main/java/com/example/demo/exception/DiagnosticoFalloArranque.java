package com.example.demo.exception;

import org.flywaydb.core.api.FlywayException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringBootExceptionReporter;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.Ordered;

import com.example.demo.EjecucionRecurrentesOrquestador.FalloBusquedaUsuariosAlArrancar;

public final class DiagnosticoFalloArranque implements SpringBootExceptionReporter, Ordered {
    private static final Logger logger = LoggerFactory.getLogger(DiagnosticoFalloArranque.class);

    // Firma que utiliza Spring Boot para construir sus reporteros de arranque.
    public DiagnosticoFalloArranque(ConfigurableApplicationContext contexto) {}

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }

    @Override
    public boolean reportException(Throwable fallo) {
        for (int nivel = 0; fallo != null && nivel < 16; nivel++, fallo = fallo.getCause()) {
            if (fallo instanceof FlywayException) {
                registrar("migracion_flyway", fallo);
                return true;
            }
            if (fallo instanceof FalloBusquedaUsuariosAlArrancar) {
                registrar("buscar_usuarios_arranque", fallo.getCause());
                return true;
            }
        }
        return false;
    }

    private void registrar(String fase, Throwable fallo) {
        logger.error("Fallo de arranque: fase={}, excepcion={}, sqlstate={}",
                fase, fallo.getClass().getName(), DiagnosticoJdbc.obtenerSqlState(fallo));
    }
}
