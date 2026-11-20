
package com.example.demo.ingreso;

import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.demo.notificacion.NotificacionService;
import com.example.demo.notificacion.TipoNotificacion;
import com.example.demo.recurrente.MotivoFalloRecurrente;
import com.example.demo.usuario.BloqueoFinancieroUsuario;

import jakarta.persistence.EntityManager;

@Service
public class IngresoRecurrenteEjecucionFalloService {

    private final IngresoRecurrenteEjecucionRepository ejecucionRepository;
    private final IngresoRecurrenteEjecucionIntentoRepository intentoRepository;
    private final NotificacionService notificacionService;
    private final BloqueoFinancieroUsuario bloqueoFinanciero;
    private final EntityManager entityManager;

    public IngresoRecurrenteEjecucionFalloService(
            IngresoRecurrenteEjecucionRepository ejecucionRepository,
            IngresoRecurrenteEjecucionIntentoRepository intentoRepository,
            NotificacionService notificacionService,
            BloqueoFinancieroUsuario bloqueoFinanciero,
            EntityManager entityManager) {

        this.ejecucionRepository = ejecucionRepository;
        this.intentoRepository = intentoRepository;
        this.notificacionService = notificacionService;
        this.bloqueoFinanciero = bloqueoFinanciero;
        this.entityManager = entityManager;
    }

    @Transactional
    public void registrarIntentoFallido(Long ejecucionId, Instant fechaIntento) {

        Optional<Long> usuarioId = ejecucionRepository.buscarUsuarioId(ejecucionId);
        if (usuarioId.isEmpty()) {
            return;
        }
        bloqueoFinanciero.bloquear(usuarioId.get());

        IngresoRecurrenteEjecucion ejecucion = ejecucionRepository
                .buscarPorIdConBloqueo(ejecucionId)
                .orElse(null);

        if (ejecucion == null) {
            return;
        }

        entityManager.refresh(ejecucion);
        if (ejecucion.getEstado()
                != EstadoIngresoRecurrenteEjecucion.PENDIENTE) {
            return;
        }

        var motivo = MotivoFalloRecurrente.INGRESO_TECNICO;

        Integer intentos = ejecucion.getNumeroIntentos();

        ejecucion.setNumeroIntentos(
                (intentos == null ? 0 : intentos) + 1
        );

        Instant ultimoIntento = ejecucion.getFechaUltimoIntento();
        if (ultimoIntento == null || fechaIntento.isAfter(ultimoIntento)) {
            ejecucion.setFechaUltimoIntento(fechaIntento);
            ejecucion.setUltimoError(motivo.mensaje());
        }

        ejecucionRepository.save(ejecucion);

        IngresoRecurrenteEjecucionIntento intento =
                new IngresoRecurrenteEjecucionIntento();

        intento.setEjecucion(ejecucion);
        intento.setFechaIntento(fechaIntento);
        intento.setResultado(
                ResultadoIngresoRecurrenteIntento.FALLIDO
        );
        intento.setError(motivo.mensaje());

        intentoRepository.save(intento);

        notificacionService.registrarNotificacionIngreso(
                ejecucion,
                intento,
                TipoNotificacion.INGRESO_RECURRENTE_FALLIDO,
                motivo.tituloAviso(),
                motivo.mensajeAviso(ejecucion.getNombre())
        );
    }
}
