

package com.example.demo.gasto;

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
public class GastoRecurrenteEjecucionFalloService {

    private final GastoRecurrenteEjecucionRepository ejecucionRepository;
    private final GastoRecurrenteEjecucionIntentoRepository intentoRepository;
    private final NotificacionService notificacionService;
    private final BloqueoFinancieroUsuario bloqueoFinanciero;
    private final EntityManager entityManager;

    public GastoRecurrenteEjecucionFalloService(
            GastoRecurrenteEjecucionRepository ejecucionRepository,
            GastoRecurrenteEjecucionIntentoRepository intentoRepository,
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
    public void registrarIntentoFallido(Long ejecucionId, MotivoFalloRecurrente motivo, Instant fechaIntento) {

        Optional<Long> usuarioId = ejecucionRepository.buscarUsuarioId(ejecucionId);
        if (usuarioId.isEmpty()) {
            return;
        }
        bloqueoFinanciero.bloquear(usuarioId.get());

        GastoRecurrenteEjecucion ejecucion = ejecucionRepository
                .buscarPorIdConBloqueo(ejecucionId)
                .orElse(null);

        if (ejecucion == null) {
            return;
        }

        entityManager.refresh(ejecucion);
        if (ejecucion.getEstado()
                != EstadoGastoRecurrenteEjecucion.PENDIENTE) {
            return;
        }

        Integer intentos = ejecucion.getNumeroIntentos();

        ejecucion.setNumeroIntentos(
                (intentos == null ? 0 : intentos) + 1);

        Instant ultimoIntento = ejecucion.getFechaUltimoIntento();
        if (ultimoIntento == null || fechaIntento.isAfter(ultimoIntento)) {
            ejecucion.setFechaUltimoIntento(fechaIntento);
            ejecucion.setUltimoError(motivo.mensaje());
        }

        ejecucionRepository.save(ejecucion);

        GastoRecurrenteEjecucionIntento intento =
                new GastoRecurrenteEjecucionIntento();

        intento.setEjecucion(ejecucion);
        intento.setFechaIntento(fechaIntento);
        intento.setResultado(
                ResultadoGastoRecurrenteIntento.FALLIDO);
        intento.setError(motivo.mensaje());

        intentoRepository.save(intento);

        notificacionService.registrarNotificacionGasto(
                ejecucion,
                intento,
                TipoNotificacion.GASTO_RECURRENTE_FALLIDO,
                motivo.tituloAviso(),
                motivo.mensajeAviso(ejecucion.getNombre())
        );
    }
}
