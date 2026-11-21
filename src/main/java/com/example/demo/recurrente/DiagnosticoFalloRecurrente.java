package com.example.demo.recurrente;

import org.slf4j.Logger;

import com.example.demo.exception.DiagnosticoJdbc;

public final class DiagnosticoFalloRecurrente {
    private DiagnosticoFalloRecurrente() {}

    public static void registrar(Logger logger, String fase, Long id, Throwable fallo) {
        logger.error("Fallo de recurrencia: fase={}, id={}, excepcion={}, sqlstate={}",
                fase, id, fallo.getClass().getName(), DiagnosticoJdbc.obtenerSqlState(fallo));
    }
}
