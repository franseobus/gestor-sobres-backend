package com.example.demo.recurrente;

import com.example.demo.exception.CoberturaInsuficienteException;

public enum MotivoFalloRecurrente {
    SALDO_INSUFICIENTE(CoberturaInsuficienteException.MENSAJE, "Gasto"),
    GASTO_TECNICO("No se pudo ejecutar el gasto recurrente.", "Gasto"),
    INGRESO_TECNICO("No se pudo ejecutar el ingreso recurrente.", "Ingreso");

    private final String mensaje;
    private final String tipoRecurrencia;

    MotivoFalloRecurrente(String mensaje, String tipoRecurrencia) {
        this.mensaje = mensaje;
        this.tipoRecurrencia = tipoRecurrencia;
    }

    public static MotivoFalloRecurrente clasificarGasto(RuntimeException fallo) {
        return fallo instanceof CoberturaInsuficienteException ? SALDO_INSUFICIENTE : GASTO_TECNICO;
    }

    /** Proyecta solo el literal funcional conocido. El texto almacenado nunca se devuelve. */
    public static MotivoFalloRecurrente proyectarGastoFallido(String errorGuardado) {
        return SALDO_INSUFICIENTE.mensaje.equals(errorGuardado) ? SALDO_INSUFICIENTE : GASTO_TECNICO;
    }

    public String mensaje() {
        return mensaje;
    }

    public String tituloAviso() {
        return tipoRecurrencia + " recurrente pendiente";
    }

    public String mensajeAviso(String nombre) {
        String nombreVisible = nombre == null || nombre.isBlank() ? tipoRecurrencia + " recurrente" : nombre;
        String aviso = "No se pudo ejecutar «" + nombreVisible + "». " + mensaje;
        return aviso.length() > 500 ? aviso.substring(0, 500) : aviso;
    }
}
