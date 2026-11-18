
package com.example.demo.ingreso;

import java.time.LocalDateTime;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.demo.notificacion.NotificacionService;
import com.example.demo.notificacion.TipoNotificacion;

@Service
public class IngresoRecurrenteEjecucionFalloService {

    private final IngresoRecurrenteEjecucionRepository ejecucionRepository;
    private final IngresoRecurrenteEjecucionIntentoRepository intentoRepository;
    private final NotificacionService notificacionService;

    public IngresoRecurrenteEjecucionFalloService(
            IngresoRecurrenteEjecucionRepository ejecucionRepository,
            IngresoRecurrenteEjecucionIntentoRepository intentoRepository,
            NotificacionService notificacionService) {

        this.ejecucionRepository = ejecucionRepository;
        this.intentoRepository = intentoRepository;
        this.notificacionService = notificacionService;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void registrarIntentoFallido(Long ejecucionId, String error) {

        IngresoRecurrenteEjecucion ejecucion = ejecucionRepository
                .buscarPorIdConBloqueo(ejecucionId)
                .orElse(null);

        if (ejecucion == null) {
            return;
        }

        if (ejecucion.getEstado()
                != EstadoIngresoRecurrenteEjecucion.PENDIENTE) {
            return;
        }

        LocalDateTime ahora = LocalDateTime.now();

        String errorNormalizado;

        if (error == null || error.isBlank()) {
            errorNormalizado =
                    "No se pudo ejecutar el ingreso recurrente.";
        } else {
            errorNormalizado =
                    error.length() > 500
                            ? error.substring(0, 500)
                            : error;
        }

        Integer intentos = ejecucion.getNumeroIntentos();

        ejecucion.setNumeroIntentos(
                (intentos == null ? 0 : intentos) + 1
        );

        ejecucion.setFechaUltimoIntento(ahora);
        ejecucion.setUltimoError(errorNormalizado);

        ejecucionRepository.save(ejecucion);

        IngresoRecurrenteEjecucionIntento intento =
                new IngresoRecurrenteEjecucionIntento();

        intento.setEjecucion(ejecucion);
        intento.setFechaIntento(ahora);
        intento.setResultado(
                ResultadoIngresoRecurrenteIntento.FALLIDO
        );
        intento.setError(errorNormalizado);

        intentoRepository.save(intento);

        String nombreIngreso = ejecucion.getNombre();

        if (nombreIngreso == null || nombreIngreso.isBlank()) {
            nombreIngreso = "Ingreso recurrente";
        }

        String mensaje = "No se pudo ejecutar «"
                + nombreIngreso
                + "». "
                + errorNormalizado;

        if (mensaje.length() > 500) {
            mensaje = mensaje.substring(0, 500);
        }

        notificacionService.registrarNotificacionIngreso(
                ejecucion,
                intento,
                TipoNotificacion.INGRESO_RECURRENTE_FALLIDO,
                "Ingreso recurrente pendiente",
                mensaje
        );
    }
}
