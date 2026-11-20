package com.example.demo.gasto;

import java.time.LocalDate;
import java.util.List;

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
public class GastoRecurrenteEjecucionIntentoService {

    private final GastoRecurrenteEjecucionRepository ejecucionRepository;
    private final MovimientoRepository movimientoRepository;
    private final MovimientoService movimientoService;
    private final GastoRecurrenteEjecucionIntentoRepository intentoRepository;
    private final NotificacionService notificacionService;
    private final BloqueoEjecucionRecurrente bloqueoEjecucion;
    private final EntityManager entityManager;
    private final TiempoNegocio tiempo;

    public GastoRecurrenteEjecucionIntentoService(
            GastoRecurrenteEjecucionRepository ejecucionRepository,
            MovimientoRepository movimientoRepository,
            MovimientoService movimientoService,
            GastoRecurrenteEjecucionIntentoRepository intentoRepository,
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
        var bloqueada = bloqueoEjecucion.bloquearGasto(ejecucionId);
        if (bloqueada.isEmpty()) {
            return false;
        }
        GastoRecurrenteEjecucion ejecucion = bloqueada.get();
        LocalDate hoy = tiempo.hoy();
        if (corte != null) {
            corte.validar(hoy);
        }

        if (ejecucion.getEstado()
                != EstadoGastoRecurrenteEjecucion.PENDIENTE) {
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

        boolean gastoRecuperado =
                intentosPrevios != null && intentosPrevios > 0;

        GastoRecurrente gasto = ejecucion.getGastoRecurrente();
        var previo = movimientoRepository.findByGastoRecurrente_IdAndPeriodoRecurrente(
                gasto.getId(), ejecucion.getPeriodo());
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
            if (!movimientoService.registrarEjecucionGastoRecurrente(ejecucion, hoy)) {
                return false;
            }
            movimiento = movimientoRepository.findByGastoRecurrente_IdAndPeriodoRecurrente(
                    gasto.getId(), ejecucion.getPeriodo()).orElseThrow(() -> new IllegalStateException(
                            "No se encontró el movimiento de la ejecución recurrente."));
        }

        var ahora = tiempo.instante();
        ejecucion.setMovimiento(movimiento);
        ejecucion.setEstado(
                EstadoGastoRecurrenteEjecucion.EJECUTADO
        );

        ejecucion.setNumeroIntentos(
                (intentosPrevios == null ? 0 : intentosPrevios) + 1
        );

        ejecucion.setFechaUltimoIntento(ahora);
        ejecucion.setFechaEjecucion(ahora);
        ejecucion.setUltimoError(null);

        ejecucionRepository.save(ejecucion);

        GastoRecurrenteEjecucionIntento intento =
                new GastoRecurrenteEjecucionIntento();

        intento.setEjecucion(ejecucion);
        intento.setFechaIntento(ahora);
        intento.setResultado(
                ResultadoGastoRecurrenteIntento.EJECUTADO
        );
        intento.setError(null);

        intentoRepository.save(intento);

        if (gastoRecuperado) {

            List<GastoRecurrenteEjecucionIntento> intentosAnteriores =
                    intentoRepository.findAllByEjecucion_IdOrderByFechaIntentoAscIdAsc(
                            ejecucionId
                    );

            long fallosPrevios = intentosAnteriores.stream()
                    .filter(i -> i.getResultado()
                            == ResultadoGastoRecurrenteIntento.FALLIDO)
                    .count();

            String nombreGasto = ejecucion.getNombre();

            if (nombreGasto == null || nombreGasto.isBlank()) {
                nombreGasto = "Gasto recurrente";
            }

            String mensaje = "El gasto recurrente «"
                    + nombreGasto
                    + "» se ha ejecutado correctamente después de "
                    + fallosPrevios
                    + " intento(s) fallido(s).";

            notificacionService.registrarNotificacionGasto(
                    ejecucion,
                    intento,
                    TipoNotificacion.GASTO_RECURRENTE_RECUPERADO,
                    "Gasto recurrente ejecutado",
                    mensaje
            );
        }

        return true;
    }
    private void enviarARevision(GastoRecurrenteEjecucion ejecucion) {
        ejecucion.setEstado(EstadoGastoRecurrenteEjecucion.PENDIENTE_REVISION);
        notificacionService.registrarRevision(ejecucion);
    }
}
