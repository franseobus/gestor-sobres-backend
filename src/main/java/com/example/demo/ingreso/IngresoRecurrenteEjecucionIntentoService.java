

package com.example.demo.ingreso;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.demo.movimiento.Movimiento;
import com.example.demo.movimiento.MovimientoRepository;
import com.example.demo.movimiento.MovimientoService;
import com.example.demo.notificacion.NotificacionService;
import com.example.demo.notificacion.TipoNotificacion;
import com.example.demo.usuario.BloqueoFinancieroUsuario;

import jakarta.persistence.EntityManager;

@Service
public class IngresoRecurrenteEjecucionIntentoService {

    private final IngresoRecurrenteEjecucionRepository ejecucionRepository;
    private final MovimientoRepository movimientoRepository;
    private final MovimientoService movimientoService;
    private final IngresoRecurrenteEjecucionIntentoRepository intentoRepository;
    private final NotificacionService notificacionService;
    private final BloqueoFinancieroUsuario bloqueoFinanciero;
    private final EntityManager entityManager;

    public IngresoRecurrenteEjecucionIntentoService(
            IngresoRecurrenteEjecucionRepository ejecucionRepository,
            MovimientoRepository movimientoRepository,
            MovimientoService movimientoService,
            IngresoRecurrenteEjecucionIntentoRepository intentoRepository,
            NotificacionService notificacionService,
            BloqueoFinancieroUsuario bloqueoFinanciero,
            EntityManager entityManager) {

        this.ejecucionRepository = ejecucionRepository;
        this.movimientoRepository = movimientoRepository;
        this.movimientoService = movimientoService;
        this.intentoRepository = intentoRepository;
        this.notificacionService = notificacionService;
        this.bloqueoFinanciero = bloqueoFinanciero;
        this.entityManager = entityManager;
    }

    @Transactional
    public boolean intentarEjecutar(
            Long ejecucionId,
            LocalDate fechaEjecucion) {

        Optional<Long> usuarioId = ejecucionRepository.buscarUsuarioId(ejecucionId);
        if (usuarioId.isEmpty()) {
            return false;
        }
        bloqueoFinanciero.bloquear(usuarioId.get());

        Optional<IngresoRecurrenteEjecucion> resultado =
                ejecucionRepository.buscarPorIdConBloqueo(ejecucionId);

        if (resultado.isEmpty()) {
            return false;
        }

        IngresoRecurrenteEjecucion ejecucion = resultado.get();
        // La consulta con bloqueo puede devolver una instancia ya gestionada por JPA.
        entityManager.refresh(ejecucion);

        if (ejecucion.getEstado()
                != EstadoIngresoRecurrenteEjecucion.PENDIENTE) {
            return false;
        }

        Integer intentosPrevios = ejecucion.getNumeroIntentos();

        boolean ingresoRecuperado =
                intentosPrevios != null && intentosPrevios > 0;

        LocalDateTime ahora = LocalDateTime.now();

        IngresoRecurrente ingreso = ejecucion.getIngresoRecurrente();
        entityManager.refresh(ingreso);

        movimientoService.registrarEjecucionIngresoRecurrente(
                ejecucion,
                fechaEjecucion
        );

        Optional<Movimiento> movimientoEncontrado =
                movimientoRepository.findByIngresoRecurrente_IdAndPeriodoRecurrente(
                        ingreso.getId(),
                        ejecucion.getPeriodo()
                );

        if (movimientoEncontrado.isEmpty()) {
            throw new IllegalStateException(
                    "No se encontró el movimiento de la ejecución del ingreso recurrente."
            );
        }

        Movimiento movimiento = movimientoEncontrado.get();

        ejecucion.setMovimiento(movimiento);
        ejecucion.setEstado(
                EstadoIngresoRecurrenteEjecucion.EJECUTADO
        );

        ejecucion.setNumeroIntentos(
                (intentosPrevios == null ? 0 : intentosPrevios) + 1
        );

        ejecucion.setFechaUltimoIntento(ahora);
        ejecucion.setFechaEjecucion(ahora);
        ejecucion.setUltimoError(null);

        ejecucionRepository.save(ejecucion);

        // Actualizamos la fecha de la última ejecución del ingreso.
        ingreso.setUltimaEjecucion(fechaEjecucion);

        IngresoRecurrenteEjecucionIntento intento =
                new IngresoRecurrenteEjecucionIntento();

        intento.setEjecucion(ejecucion);
        intento.setFechaIntento(ahora);
        intento.setResultado(
                ResultadoIngresoRecurrenteIntento.EJECUTADO
        );
        intento.setError(null);

        intentoRepository.save(intento);

        if (ingresoRecuperado) {

            String nombreIngreso = ejecucion.getNombre();

            if (nombreIngreso == null || nombreIngreso.isBlank()) {
                nombreIngreso = "Ingreso recurrente";
            }

            String mensaje = "El ingreso recurrente «"
                    + nombreIngreso
                    + "» se ha registrado correctamente después de "
                    + intentosPrevios
                    + " intento(s) fallido(s).";

            notificacionService.registrarNotificacionIngreso(
                    ejecucion,
                    intento,
                    TipoNotificacion.INGRESO_RECURRENTE_RECUPERADO,
                    "Ingreso recurrente registrado",
                    mensaje
            );
        }

        return true;
    }
}
