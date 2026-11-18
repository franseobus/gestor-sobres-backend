

package com.example.demo.gasto;

import java.time.LocalDateTime;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.demo.notificacion.NotificacionService;
import com.example.demo.notificacion.TipoNotificacion;

@Service
public class GastoRecurrenteEjecucionFalloService {

    private final GastoRecurrenteEjecucionRepository ejecucionRepository;
    private final GastoRecurrenteEjecucionIntentoRepository intentoRepository;
    private final NotificacionService notificacionService;

    public GastoRecurrenteEjecucionFalloService(
            GastoRecurrenteEjecucionRepository ejecucionRepository,
            GastoRecurrenteEjecucionIntentoRepository intentoRepository,
            NotificacionService notificacionService) {

        this.ejecucionRepository = ejecucionRepository;
        this.intentoRepository = intentoRepository;
        this.notificacionService = notificacionService;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void registrarIntentoFallido(Long ejecucionId, String error) {

        GastoRecurrenteEjecucion ejecucion = ejecucionRepository
                .buscarPorIdConBloqueo(ejecucionId)
                .orElse(null);

        if (ejecucion == null) {
            return;
        }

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
