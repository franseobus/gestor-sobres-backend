
package com.example.demo.notificacion;

import java.util.List;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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
            @AuthenticationPrincipal Jwt jwt) {

        Long usuarioId = jwt.getClaim("usuarioId");

        return notificacionService.consultarNotificaciones(usuarioId);
    }

    @GetMapping("/no-leidas/count")
    public long contarNotificacionesNoLeidas(
            @AuthenticationPrincipal Jwt jwt) {

        Long usuarioId = jwt.getClaim("usuarioId");

        return notificacionService.contarNotificacionesNoLeidas(usuarioId);
    }

    @PatchMapping("/{id}/leer")
    public void marcarComoLeida(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable Long id) {

        Long usuarioId = jwt.getClaim("usuarioId");

        notificacionService.marcarComoLeida(usuarioId, id);
    }
}
