

package com.example.demo.ingreso;

import java.time.LocalDate;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.demo.movimiento.Movimiento;
import com.example.demo.movimiento.MovimientoRepository;
import com.example.demo.movimiento.MovimientoService;
import com.example.demo.notificacion.NotificacionService;
import com.example.demo.notificacion.TipoNotificacion;
import com.example.demo.recurrente.BloqueoEjecucionRecurrente;
import com.example.demo.recurrente.CorteRecurrente;
import com.example.demo.recurrente.EvidenciaRecurrencia;
import com.example.demo.temporal.TiempoNegocio;

import jakarta.persistence.EntityManager;

@Service
public class IngresoRecurrenteEjecucionIntentoService {

    private final IngresoRecurrenteEjecucionRepository ejecucionRepository;
    private final MovimientoRepository movimientoRepository;
    private final MovimientoService movimientoService;
    private final IngresoRecurrenteEjecucionIntentoRepository intentoRepository;
    private final NotificacionService notificacionService;
    private final BloqueoEjecucionRecurrente bloqueoEjecucion;
    private final EntityManager entityManager;
    private final TiempoNegocio tiempo;

    public IngresoRecurrenteEjecucionIntentoService(
            IngresoRecurrenteEjecucionRepository ejecucionRepository,
            MovimientoRepository movimientoRepository,
            MovimientoService movimientoService,
            IngresoRecurrenteEjecucionIntentoRepository intentoRepository,
            NotificacionService notificacionService,
            BloqueoEjecucionRecurrente bloqueoEjecucion,
            EntityManager entityManager,
            TiempoNegocio tiempo) {
        this.tiempo = tiempo;

        this.ejecucionRepository = ejecucionRepository;
        this.movimientoRepository = movimientoRepository;
        this.movimientoService = movimientoService;
        this.intentoRepository = intentoRepository;
        this.notificacionService = notificacionService;
        this.bloqueoEjecucion = bloqueoEjecucion;
        this.entityManager = entityManager;
    }

    @Transactional
    public boolean intentarEjecutar(
            Long ejecucionId,
            LocalDate fechaEjecucion) {
        return intentarEjecutar(ejecucionId, fechaEjecucion, null);
    }

    @Transactional
    public boolean intentarEjecutarDelCiclo(Long ejecucionId, CorteRecurrente corte) {
        return intentarEjecutar(ejecucionId, corte.fecha(), corte);
    }

    private boolean intentarEjecutar(Long ejecucionId, LocalDate fechaEjecucion, CorteRecurrente corte) {
        var bloqueada = bloqueoEjecucion.bloquearIngreso(ejecucionId);
        if (bloqueada.isEmpty()) {
            return false;
        }
        IngresoRecurrenteEjecucion ejecucion = bloqueada.get();
        if (corte != null) {
            corte.validar(tiempo.hoy());
        }

        if (ejecucion.getEstado()
                != EstadoIngresoRecurrenteEjecucion.PENDIENTE) {
            return false;
        }

        if (!EvidenciaRecurrencia.snapshotValido(ejecucion)) {
            enviarARevision(ejecucion);
            return false;
        }

        if (ejecucion.getFechaProgramada().isAfter(fechaEjecucion)) {
            return false;
        }

        Integer intentosPrevios = ejecucion.getNumeroIntentos();

        boolean ingresoRecuperado =
                intentosPrevios != null && intentosPrevios > 0;

        IngresoRecurrente ingreso = ejecucion.getIngresoRecurrente();
        entityManager.refresh(ingreso);

        var previo = movimientoRepository.findByIngresoRecurrente_IdAndPeriodoRecurrente(
                ingreso.getId(), ejecucion.getPeriodo());
        Movimiento movimiento;
        if (previo.isPresent()) {
            movimiento = previo.get();
            entityManager.refresh(movimiento);
            if (!EvidenciaRecurrencia.concuerda(ejecucion, movimiento, fechaEjecucion)
                    || bloqueoEjecucion.movimientoYaVinculado(movimiento.getId())) {
                enviarARevision(ejecucion);
                return false;
            }
        } else {
            if (!movimientoService.registrarEjecucionIngresoRecurrente(ejecucion)) {
                return false;
            }
            movimiento = movimientoRepository.findByIngresoRecurrente_IdAndPeriodoRecurrente(
                    ingreso.getId(), ejecucion.getPeriodo()).orElseThrow(() -> new IllegalStateException(
                            "No se encontró el movimiento de la ejecución recurrente."));
        }

        var ahora = tiempo.instante();
        ejecucion.setMovimiento(movimiento);
        ejecucion.setEstado(
                EstadoIngresoRecurrenteEjecucion.EJECUTADO
        );

        ejecucion.setNumeroIntentos(
                (intentosPrevios == null ? 0 : intentosPrevios) + 1
        );

        ejecucion.setFechaUltimoIntento(ahora);
        ejecucion.setFechaEjecucion(ahora);
        ejecucion.setUltimoError(null);

        ejecucionRepository.save(ejecucion);

        // Actualizamos la fecha de la última ejecución del ingreso.
        ingreso.setUltimaEjecucion(fechaEjecucion);

        IngresoRecurrenteEjecucionIntento intento =
                new IngresoRecurrenteEjecucionIntento();

        intento.setEjecucion(ejecucion);
        intento.setFechaIntento(ahora);
        intento.setResultado(
                ResultadoIngresoRecurrenteIntento.EJECUTADO
        );
        intento.setError(null);

        intentoRepository.save(intento);

        if (ingresoRecuperado) {

            String nombreIngreso = ejecucion.getNombre();

            if (nombreIngreso == null || nombreIngreso.isBlank()) {
                nombreIngreso = "Ingreso recurrente";
            }

            String mensaje = "El ingreso recurrente «"
                    + nombreIngreso
                    + "» se ha registrado correctamente después de "
                    + intentosPrevios
                    + " intento(s) fallido(s).";

            notificacionService.registrarNotificacionIngreso(
                    ejecucion,
                    intento,
                    TipoNotificacion.INGRESO_RECURRENTE_RECUPERADO,
                    "Ingreso recurrente registrado",
                    mensaje
            );
        }

        return true;
    }
    private void enviarARevision(IngresoRecurrenteEjecucion ejecucion) {
        ejecucion.setEstado(EstadoIngresoRecurrenteEjecucion.PENDIENTE_REVISION);
        notificacionService.registrarRevision(ejecucion);
    }
}
