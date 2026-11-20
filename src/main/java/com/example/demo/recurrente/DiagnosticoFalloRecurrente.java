package com.example.demo.recurrente;

import java.sql.SQLException;
import java.util.regex.Pattern;

import org.slf4j.Logger;

public final class DiagnosticoFalloRecurrente {
    private static final Pattern SQLSTATE = Pattern.compile("[A-Z0-9]{5}");

    private DiagnosticoFalloRecurrente() {}

    public static void registrar(Logger logger, String fase, Long id, Throwable fallo) {
        logger.error("Fallo de recurrencia: fase={}, id={}, excepcion={}, sqlstate={}",
                fase, id, fallo.getClass().getName(), obtenerSqlState(fallo));
    }

    private static String obtenerSqlState(Throwable fallo) {
        try {
            for (int nivel = 0; fallo != null && nivel < 16; nivel++, fallo = fallo.getCause()) {
                if (fallo instanceof SQLException sql) {
                    String estado = sql.getSQLState();
                    if (estado != null && SQLSTATE.matcher(estado).matches()) {
                        return estado;
                    }
                }
            }
        } catch (RuntimeException accesoFallido) {
            // El diagnóstico auxiliar no debe sustituir el fallo que se está tratando.
        }
        return "-";
    }
}
