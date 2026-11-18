

package com.example.demo.gasto;

import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.demo.notificacion.NotificacionService;
import com.example.demo.notificacion.TipoNotificacion;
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
    public void registrarIntentoFallido(Long ejecucionId, String error) {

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

        LocalDateTime ahora = LocalDateTime.now();

        String errorNormalizado;

        if (error == null || error.isBlank()) {
            errorNormalizado =
                    "No se pudo ejecutar el gasto recurrente.";
        } else {
            errorNormalizado =
                    error.length() > 500
                            ? error.substring(0, 500)
                            : error;
        }

        Integer intentos = ejecucion.getNumeroIntentos();

        ejecucion.setNumeroIntentos(
                (intentos == null ? 0 : intentos) + 1);

        ejecucion.setFechaUltimoIntento(ahora);
        ejecucion.setUltimoError(errorNormalizado);

        ejecucionRepository.save(ejecucion);

        GastoRecurrenteEjecucionIntento intento =
                new GastoRecurrenteEjecucionIntento();

        intento.setEjecucion(ejecucion);
        intento.setFechaIntento(ahora);
        intento.setResultado(
                ResultadoGastoRecurrenteIntento.FALLIDO);
        intento.setError(errorNormalizado);

        intentoRepository.save(intento);

        String nombreGasto = ejecucion.getNombre();

        if (nombreGasto == null || nombreGasto.isBlank()) {
            nombreGasto = "Gasto recurrente";
        }

        String mensaje = "No se pudo ejecutar «"
                + nombreGasto
                + "». "
                + errorNormalizado;

        if (mensaje.length() > 500) {
            mensaje = mensaje.substring(0, 500);
        }

        notificacionService.registrarNotificacionGasto(
                ejecucion,
                intento,
                TipoNotificacion.GASTO_RECURRENTE_FALLIDO,
                "Gasto recurrente pendiente",
                mensaje
        );
    }
}
