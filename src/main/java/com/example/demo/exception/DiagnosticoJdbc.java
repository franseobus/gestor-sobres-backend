package com.example.demo.exception;

import java.sql.SQLException;
import java.util.regex.Pattern;

public final class DiagnosticoJdbc {
    private static final Pattern SQLSTATE = Pattern.compile("[A-Z0-9]{5}");

    private DiagnosticoJdbc() {}

    public static String obtenerSqlState(Throwable fallo) {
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
