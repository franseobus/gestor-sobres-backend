
package com.example.demo.notificacion;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.example.demo.gasto.GastoRecurrenteEjecucion;
import com.example.demo.gasto.GastoRecurrenteEjecucionIntento;
import com.example.demo.gasto.ResultadoGastoRecurrenteIntento;
import com.example.demo.ingreso.IngresoRecurrenteEjecucion;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionIntento;
import com.example.demo.ingreso.ResultadoIngresoRecurrenteIntento;
import com.example.demo.notificacion.dto.NotificacionResponse;
import com.example.demo.recurrente.MotivoFalloRecurrente;
import com.example.demo.temporal.TiempoNegocio;

@Service
public class NotificacionService {

    private final NotificacionRepository notificacionRepository;
    private final TiempoNegocio tiempo;

    public NotificacionService(
            NotificacionRepository notificacionRepository,
            TiempoNegocio tiempo) {
        this.tiempo = tiempo;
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

        notificacion.setFechaCreacion(tiempo.instante());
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

        notificacion.setFechaCreacion(tiempo.instante());
        notificacionRepository.save(notificacion);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void registrarRevision(GastoRecurrenteEjecucion ejecucion) {
        Notificacion notificacion = nuevaRevision();
        notificacion.setUsuario(ejecucion.getGastoRecurrente().getUsuario());
        notificacion.setEjecucionGasto(ejecucion);
        notificacion.setFechaCreacion(tiempo.instante());
        notificacionRepository.save(notificacion);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void registrarRevision(IngresoRecurrenteEjecucion ejecucion) {
        Notificacion notificacion = nuevaRevision();
        notificacion.setUsuario(ejecucion.getIngresoRecurrente().getUsuario());
        notificacion.setEjecucionIngreso(ejecucion);
        notificacion.setFechaCreacion(tiempo.instante());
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
                .findAllByUsuario_IdOrderByFechaCreacionDescIdDesc(usuarioId)
                .stream()
                .map(notificacion -> convertirAResponse(notificacion, usuarioId))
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
            notificacion.setFechaLectura(tiempo.instante());
        }
    }

    private NotificacionResponse convertirAResponse(Notificacion notificacion, Long usuarioId) {
        TipoNotificacion tipo = notificacion.getTipo();
        var referencias = switch (tipo) {
            case GASTO_RECURRENTE_FALLIDO, GASTO_RECURRENTE_RECUPERADO ->
                    acreditarGasto(notificacion, usuarioId);
            case INGRESO_RECURRENTE_FALLIDO, INGRESO_RECURRENTE_RECUPERADO ->
                    acreditarIngreso(notificacion, usuarioId);
            case OBLIGACION_RECURRENTE_REVISION ->
                    notificacion.getEjecucionGasto() != null
                            ? acreditarGasto(notificacion, usuarioId)
                            : acreditarIngreso(notificacion, usuarioId);
        };
        var motivo = switch (tipo) {
            case GASTO_RECURRENTE_FALLIDO -> MotivoFalloRecurrente.proyectarGastoFallido(referencias.errorGasto());
            case INGRESO_RECURRENTE_FALLIDO -> MotivoFalloRecurrente.INGRESO_TECNICO;
            default -> null;
        };
        String titulo;
        String mensaje;
        if (motivo != null) {
            titulo = motivo.tituloAviso();
            mensaje = motivo.mensajeAviso(referencias.nombre());
        } else if (referencias.coherentes()) {
            titulo = notificacion.getTitulo();
            mensaje = notificacion.getMensaje();
        } else {
            titulo = "Aviso recurrente";
            mensaje = "No se pueden acreditar los datos de esta notificación.";
        }
        return new NotificacionResponse(
                notificacion.getId(),
                referencias.ejecucionId(),
                referencias.intentoId(),
                referencias.nombre(),
                referencias.tipoRecurrencia(),
                tipo,
                titulo,
                mensaje,
                notificacion.isLeida(),
                TiempoNegocio.horaMadrid(notificacion.getFechaCreacion()),
                TiempoNegocio.horaMadrid(notificacion.getFechaLectura())
        );
    }

    private ReferenciasAviso acreditarGasto(Notificacion aviso, Long usuarioId) {
        var ejecucion = aviso.getEjecucionGasto();
        boolean revision = aviso.getTipo() == TipoNotificacion.OBLIGACION_RECURRENTE_REVISION;
        if (ejecucion == null || !usuarioId.equals(ejecucion.getGastoRecurrente().getUsuario().getId())) {
            return new ReferenciasAviso(revision ? null : "GASTO", null, null, null, false, null);
        }

        var intento = aviso.getIntentoGasto();
        if (revision) {
            return new ReferenciasAviso("GASTO", ejecucion.getId(), null, ejecucion.getNombre(),
                    intento == null, null);
        }

        boolean fallo = aviso.getTipo() == TipoNotificacion.GASTO_RECURRENTE_FALLIDO;
        var resultadoEsperado = fallo ? ResultadoGastoRecurrenteIntento.FALLIDO
                : ResultadoGastoRecurrenteIntento.EJECUTADO;
        boolean valido = intento != null && ejecucion.getId().equals(intento.getEjecucion().getId())
                && intento.getResultado() == resultadoEsperado;
        return new ReferenciasAviso("GASTO", ejecucion.getId(), valido ? intento.getId() : null,
                ejecucion.getNombre(), valido, valido && fallo ? intento.getError() : null);
    }

    private ReferenciasAviso acreditarIngreso(Notificacion aviso, Long usuarioId) {
        var ejecucion = aviso.getEjecucionIngreso();
        boolean revision = aviso.getTipo() == TipoNotificacion.OBLIGACION_RECURRENTE_REVISION;
        if (ejecucion == null || !usuarioId.equals(ejecucion.getIngresoRecurrente().getUsuario().getId())) {
            return new ReferenciasAviso(revision ? null : "INGRESO", null, null, null, false, null);
        }

        var intento = aviso.getIntentoIngreso();
        if (revision) {
            return new ReferenciasAviso("INGRESO", ejecucion.getId(), null, ejecucion.getNombre(),
                    intento == null, null);
        }

        var resultadoEsperado = aviso.getTipo() == TipoNotificacion.INGRESO_RECURRENTE_FALLIDO
                ? ResultadoIngresoRecurrenteIntento.FALLIDO : ResultadoIngresoRecurrenteIntento.EJECUTADO;
        boolean valido = intento != null && ejecucion.getId().equals(intento.getEjecucion().getId())
                && intento.getResultado() == resultadoEsperado;
        return new ReferenciasAviso("INGRESO", ejecucion.getId(), valido ? intento.getId() : null,
                ejecucion.getNombre(), valido, null);
    }

    private record ReferenciasAviso(String tipoRecurrencia, Long ejecucionId, Long intentoId,
            String nombre, boolean coherentes, String errorGasto) {}
}
