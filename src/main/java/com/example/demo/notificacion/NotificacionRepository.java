
package com.example.demo.notificacion;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NotificacionRepository
        extends JpaRepository<Notificacion, Long> {

    @EntityGraph(attributePaths = {
            "ejecucionGasto.gastoRecurrente", "ejecucionIngreso.ingresoRecurrente", "intentoGasto", "intentoIngreso"
    })
    List<Notificacion> findAllByUsuario_IdOrderByFechaCreacionDescIdDesc(
            Long usuarioId
    );

    Optional<Notificacion> findByIdAndUsuario_Id(
            Long id,
            Long usuarioId
    );

    long countByUsuario_IdAndLeidaFalse(Long usuarioId);
}
