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
import com.example.demo.recurrente.CorteRecurrente;
import com.example.demo.temporal.TiempoNegocio;

@Service
public class CicloRecurrenteUsuario {

    private final IngresoRecurrenteEjecucionService ingresos;
    private final AsignacionMensualService asignaciones;
    private final GastoRecurrenteEjecucionService gastos;
    private final ConcurrentMap<Long, CompletableFuture<Void>> turnos = new ConcurrentHashMap<>();
    private final TiempoNegocio tiempo;

    public CicloRecurrenteUsuario(
            IngresoRecurrenteEjecucionService ingresos,
            AsignacionMensualService asignaciones,
            GastoRecurrenteEjecucionService gastos,
            TiempoNegocio tiempo) {
        this.tiempo = tiempo;
        this.ingresos = ingresos;
        this.asignaciones = asignaciones;
        this.gastos = gastos;
    }

    /** Devuelve false si una interrupción cancela el ciclo antes de iniciar sus fases. */
    @Transactional(propagation = Propagation.NEVER)
    public boolean procesar(Long usuarioId) {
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

            ejecutarFases(usuarioId);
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

    private void ejecutarFases(Long usuarioId) {
        LocalDate fecha = tiempo.hoy();

        for (int reinicios = 0; reinicios <= 1; reinicios++) {
            var corte = new CorteRecurrente(fecha);
            try {
                corte.validar(tiempo.hoy());
                ingresos.generarObligacionesDelCiclo(usuarioId, corte);
                corte.validar(tiempo.hoy());
                ingresos.procesarPendientesDelCiclo(usuarioId, corte);
                corte.validar(tiempo.hoy());
                asignaciones.procesarAsignacionesDelCiclo(usuarioId, corte);
                corte.validar(tiempo.hoy());
                gastos.generarObligacionesDelCiclo(usuarioId, corte);
                corte.validar(tiempo.hoy());
                gastos.procesarPendientesDelCiclo(usuarioId, corte);
                corte.validar(tiempo.hoy());
                return;
            } catch (CorteRecurrente.CambioDeDia cambio) {
                if (!cambio.vigente().isAfter(fecha)) {
                    return;
                }
                fecha = cambio.vigente();
            }
        }
    }

    private void liberarTurno(Long usuarioId, CompletableFuture<Void> turno) {
        turno.complete(null);
        turnos.remove(usuarioId, turno);
    }
}
