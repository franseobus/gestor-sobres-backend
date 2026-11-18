
package com.example.demo.ingreso;

import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.demo.notificacion.NotificacionService;
import com.example.demo.notificacion.TipoNotificacion;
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
    public void registrarIntentoFallido(Long ejecucionId, String error) {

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
