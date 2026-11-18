
package com.example.demo.notificacion.dto;

import java.time.LocalDateTime;

import com.example.demo.notificacion.TipoNotificacion;

public record NotificacionResponse(
    Long id,
    Long ejecucionId,
    Long intentoId,
    String nombreRecurrencia,
    String tipoRecurrencia,
    TipoNotificacion tipo,
    String titulo,
    String mensaje,
    boolean leida,
    LocalDateTime fechaCreacion,
    LocalDateTime fechaLectura
) {
}
