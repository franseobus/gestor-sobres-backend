package com.example.demo.recurrente;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Objects;

import com.example.demo.gasto.GastoRecurrenteEjecucion;
import com.example.demo.ingreso.IngresoRecurrenteEjecucion;
import com.example.demo.movimiento.Movimiento;
import com.example.demo.movimiento.TipoMovimiento;
import com.example.demo.sobre.Sobre;

public final class EvidenciaRecurrencia {
    private EvidenciaRecurrencia() {}

    public static boolean snapshotValido(GastoRecurrenteEjecucion ejecucion) {
        var gasto = ejecucion.getGastoRecurrente();
        return ejecucion.getMovimiento() == null && ejecucion.getSobre() != null
                && gasto.getUsuario().getId().equals(ejecucion.getSobre().getUsuario().getId())
                && datosValidos(ejecucion.getNombre(), ejecucion.getImporte(), ejecucion.getPeriodo(),
                        ejecucion.getFechaProgramada(), gasto.getFechaCreacion());
    }

    public static boolean snapshotValido(IngresoRecurrenteEjecucion ejecucion) {
        return ejecucion.getMovimiento() == null
                && datosValidos(ejecucion.getNombre(), ejecucion.getImporte(), ejecucion.getPeriodo(),
                        ejecucion.getFechaProgramada(), ejecucion.getIngresoRecurrente().getFechaCreacion());
    }

    private static boolean datosValidos(String nombre, BigDecimal importe, LocalDate periodo, LocalDate programada,
            LocalDateTime creacion) {
        return nombre != null && !nombre.isBlank() && importe != null && importe.signum() > 0
                && periodo.equals(programada.withDayOfMonth(1)) && creacion != null
                && !programada.isBefore(creacion.toLocalDate());
    }

    public static boolean acreditaOrigen(GastoRecurrenteEjecucion ejecucion, Movimiento movimiento) {
        var gasto = ejecucion.getGastoRecurrente();
        return movimiento.getTipo() == TipoMovimiento.GASTO
                && movimiento.getIngresoRecurrente() == null
                && movimiento.getGastoRecurrente() != null
                && gasto.getId().equals(movimiento.getGastoRecurrente().getId())
                && gasto.getUsuario().getId().equals(movimiento.getUsuario().getId())
                && ejecucion.getPeriodo().equals(movimiento.getPeriodoRecurrente());
    }

    public static boolean mismoSobre(GastoRecurrenteEjecucion ejecucion, Movimiento movimiento) {
        return Objects.equals(idSobre(ejecucion.getSobre()), idSobre(movimiento.getSobre()));
    }

    public static boolean concuerda(GastoRecurrenteEjecucion ejecucion, Movimiento movimiento, LocalDate hoy) {
        return acreditaOrigen(ejecucion, movimiento) && mismoSobre(ejecucion, movimiento)
                && coincideApunte(movimiento, ejecucion.getNombre(), ejecucion.getImporte(),
                        ejecucion.getFechaProgramada(), hoy);
    }

    public static boolean concuerda(IngresoRecurrenteEjecucion ejecucion, Movimiento movimiento, LocalDate hoy) {
        var ingreso = ejecucion.getIngresoRecurrente();
        return movimiento.getTipo() == TipoMovimiento.INGRESO
                && movimiento.getSobre() == null && movimiento.getGastoRecurrente() == null
                && movimiento.getIngresoRecurrente() != null
                && ingreso.getId().equals(movimiento.getIngresoRecurrente().getId())
                && ingreso.getUsuario().getId().equals(movimiento.getUsuario().getId())
                && ejecucion.getPeriodo().equals(movimiento.getPeriodoRecurrente())
                && coincideApunte(movimiento, ejecucion.getNombre(), ejecucion.getImporte(),
                        ejecucion.getFechaProgramada(), hoy);
    }

    private static boolean coincideApunte(Movimiento movimiento, String nombre, BigDecimal importe,
            LocalDate programada, LocalDate hoy) {
        // Las versiones anteriores fechaban el apunte el día del procesamiento.
        return nombre.equals(movimiento.getConcepto()) && importe.compareTo(movimiento.getImporte()) == 0
                && !movimiento.getFecha().isBefore(programada) && !movimiento.getFecha().isAfter(hoy);
    }

    private static Long idSobre(Sobre sobre) {
        return sobre == null ? null : sobre.getId();
    }
}
