
package com.example.demo.notificacion;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.example.demo.gasto.GastoRecurrenteEjecucion;
import com.example.demo.gasto.GastoRecurrenteEjecucionIntento;
import com.example.demo.ingreso.IngresoRecurrenteEjecucion;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionIntento;
import com.example.demo.notificacion.dto.NotificacionResponse;

@Service
public class NotificacionService {

    private final NotificacionRepository notificacionRepository;

    public NotificacionService(
            NotificacionRepository notificacionRepository) {
        this.notificacionRepository = notificacionRepository;
    }

    @Transactional
    public void registrarNotificacionGasto(
            GastoRecurrenteEjecucion ejecucion,
            GastoRecurrenteEjecucionIntento intento,
            TipoNotificacion tipo,
            String titulo,
            String mensaje) {

        Notificacion notificacion = new Notificacion();

        notificacion.setUsuario(
                ejecucion.getGastoRecurrente().getUsuario()
        );

        notificacion.setEjecucionGasto(ejecucion);
        notificacion.setIntentoGasto(intento);
        notificacion.setTipo(tipo);
        notificacion.setTitulo(titulo);
        notificacion.setMensaje(mensaje);

        notificacionRepository.save(notificacion);
    }

    @Transactional
    public void registrarNotificacionIngreso(
            IngresoRecurrenteEjecucion ejecucion,
            IngresoRecurrenteEjecucionIntento intento,
            TipoNotificacion tipo,
            String titulo,
            String mensaje) {

        Notificacion notificacion = new Notificacion();

        notificacion.setUsuario(
                ejecucion.getIngresoRecurrente().getUsuario()
        );

        notificacion.setEjecucionIngreso(ejecucion);
        notificacion.setIntentoIngreso(intento);
        notificacion.setTipo(tipo);
        notificacion.setTitulo(titulo);
        notificacion.setMensaje(mensaje);

        notificacionRepository.save(notificacion);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void registrarRevision(GastoRecurrenteEjecucion ejecucion) {
        Notificacion notificacion = nuevaRevision();
        notificacion.setUsuario(ejecucion.getGastoRecurrente().getUsuario());
        notificacion.setEjecucionGasto(ejecucion);
        notificacionRepository.save(notificacion);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void registrarRevision(IngresoRecurrenteEjecucion ejecucion) {
        Notificacion notificacion = nuevaRevision();
        notificacion.setUsuario(ejecucion.getIngresoRecurrente().getUsuario());
        notificacion.setEjecucionIngreso(ejecucion);
        notificacionRepository.save(notificacion);
    }

    private Notificacion nuevaRevision() {
        Notificacion notificacion = new Notificacion();
        notificacion.setTipo(TipoNotificacion.OBLIGACION_RECURRENTE_REVISION);
        notificacion.setTitulo("Obligación recurrente para revisión");
        notificacion.setMensaje("Los datos de la obligación no permiten acreditar su ejecución.");
        return notificacion;
    }

    @Transactional(readOnly = true)
    public List<NotificacionResponse> consultarNotificaciones(
            Long usuarioId) {

        return notificacionRepository
                .findAllByUsuario_IdOrderByFechaCreacionDesc(usuarioId)
                .stream()
                .map(this::convertirAResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public long contarNotificacionesNoLeidas(Long usuarioId) {

        return notificacionRepository
                .countByUsuario_IdAndLeidaFalse(usuarioId);
    }

    @Transactional
    public void marcarComoLeida(Long usuarioId, Long notificacionId) {

        Notificacion notificacion = notificacionRepository
                .findByIdAndUsuario_Id(notificacionId, usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Notificación no encontrada."
                ));

        if (!notificacion.isLeida()) {
            notificacion.setLeida(true);
            notificacion.setFechaLectura(LocalDateTime.now());
        }
    }

    private NotificacionResponse convertirAResponse(
            Notificacion notificacion) {

        if (notificacion.getEjecucionGasto() != null) {

            return new NotificacionResponse(
                    notificacion.getId(),
                    notificacion.getEjecucionGasto().getId(),
                    notificacion.getIntentoGasto() == null ? null : notificacion.getIntentoGasto().getId(),
                    notificacion.getEjecucionGasto().getNombre(),
                    "GASTO",
                    notificacion.getTipo(),
                    notificacion.getTitulo(),
                    notificacion.getMensaje(),
                    notificacion.isLeida(),
                    notificacion.getFechaCreacion(),
                    notificacion.getFechaLectura()
            );
        }

        return new NotificacionResponse(
                notificacion.getId(),
                notificacion.getEjecucionIngreso().getId(),
                notificacion.getIntentoIngreso() == null ? null : notificacion.getIntentoIngreso().getId(),
                notificacion.getEjecucionIngreso().getNombre(),
                "INGRESO",
                notificacion.getTipo(),
                notificacion.getTitulo(),
                notificacion.getMensaje(),
                notificacion.isLeida(),
                notificacion.getFechaCreacion(),
                notificacion.getFechaLectura()
        );
    }
}

