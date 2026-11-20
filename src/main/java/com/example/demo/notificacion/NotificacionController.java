
package com.example.demo.notificacion;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.demo.seguridad.UsuarioAutenticado;
import com.example.demo.notificacion.dto.NotificacionResponse;

@RestController
@RequestMapping("/api/notificaciones")
public class NotificacionController {

    private final NotificacionService notificacionService;

    public NotificacionController(
            NotificacionService notificacionService) {
        this.notificacionService = notificacionService;
    }

    @GetMapping
    public List<NotificacionResponse> consultarNotificaciones(
            @UsuarioAutenticado Long usuarioId) {

        return notificacionService.consultarNotificaciones(usuarioId);
    }

    @GetMapping("/no-leidas/count")
    public long contarNotificacionesNoLeidas(
            @UsuarioAutenticado Long usuarioId) {

        return notificacionService.contarNotificacionesNoLeidas(usuarioId);
    }

    @PatchMapping("/{id}/leer")
    public void marcarComoLeida(
            @UsuarioAutenticado Long usuarioId,
            @PathVariable Long id) {

        notificacionService.marcarComoLeida(usuarioId, id);
    }
}
