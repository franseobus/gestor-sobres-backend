package com.example.demo;

import java.time.LocalDate;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.demo.gasto.GastoRecurrenteEjecucionService;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionService;
import com.example.demo.presupuesto.AsignacionMensualService;

@Service
public class CicloRecurrenteUsuario {

    private final IngresoRecurrenteEjecucionService ingresos;
    private final AsignacionMensualService asignaciones;
    private final GastoRecurrenteEjecucionService gastos;
    private final ConcurrentMap<Long, CompletableFuture<Void>> turnos = new ConcurrentHashMap<>();

    public CicloRecurrenteUsuario(
            IngresoRecurrenteEjecucionService ingresos,
            AsignacionMensualService asignaciones,
            GastoRecurrenteEjecucionService gastos) {
        this.ingresos = ingresos;
        this.asignaciones = asignaciones;
        this.gastos = gastos;
    }

    /** Devuelve false si una interrupción cancela el ciclo antes de iniciar sus fases. */
    @Transactional(propagation = Propagation.NEVER)
    public boolean procesar(Long usuarioId, LocalDate fecha) {
        // La cola es local a la instancia. La espera no mantiene una transacción ni un bloqueo C2.
        var turno = new CompletableFuture<Void>();
        var anterior = turnos.put(usuarioId, turno);
        try {
            if (anterior != null) {
                anterior.get();
            }
            // Si el turno anterior termina a la vez que llega la interrupción, get puede devolver su resultado.
            if (Thread.currentThread().isInterrupted()) {
                return false;
            }

            ingresos.generarObligaciones(usuarioId, fecha);
            ingresos.procesarEjecucionesPendientes(usuarioId, fecha);
            asignaciones.procesarAsignacionesMensuales(usuarioId);
            gastos.generarObligaciones(usuarioId, fecha);
            gastos.procesarEjecucionesPendientes(usuarioId, fecha);
            return true;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException ex) {
            throw new IllegalStateException("El turno anterior terminó con un error de coordinación", ex.getCause());
        } finally {
            if (anterior == null || anterior.isDone()) {
                liberarTurno(usuarioId, turno);
            } else {
                // El sucesor de un turno cancelado debe seguir esperando al ciclo activo.
                anterior.whenComplete((resultado, error) -> liberarTurno(usuarioId, turno));
            }
        }
    }

    private void liberarTurno(Long usuarioId, CompletableFuture<Void> turno) {
        turno.complete(null);
        turnos.remove(usuarioId, turno);
    }
}
