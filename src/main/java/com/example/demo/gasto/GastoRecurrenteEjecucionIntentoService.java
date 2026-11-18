package com.example.demo.gasto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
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
public class GastoRecurrenteEjecucionIntentoService {

    private final GastoRecurrenteEjecucionRepository ejecucionRepository;
    private final MovimientoRepository movimientoRepository;
    private final MovimientoService movimientoService;
    private final GastoRecurrenteEjecucionIntentoRepository intentoRepository;
    private final NotificacionService notificacionService;
    private final BloqueoFinancieroUsuario bloqueoFinanciero;
    private final EntityManager entityManager;

    public GastoRecurrenteEjecucionIntentoService(
            GastoRecurrenteEjecucionRepository ejecucionRepository,
            MovimientoRepository movimientoRepository,
            MovimientoService movimientoService,
            GastoRecurrenteEjecucionIntentoRepository intentoRepository,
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

        Optional<GastoRecurrenteEjecucion> resultado =
                ejecucionRepository.buscarPorIdConBloqueo(ejecucionId);

        if (resultado.isEmpty()) {
            return false;
        }

        GastoRecurrenteEjecucion ejecucion = resultado.get();
        // La consulta con bloqueo puede devolver una instancia ya gestionada por JPA.
        entityManager.refresh(ejecucion);

        if (ejecucion.getEstado()
                != EstadoGastoRecurrenteEjecucion.PENDIENTE) {
            return false;
        }

        Integer intentosPrevios = ejecucion.getNumeroIntentos();

        boolean gastoRecuperado =
                intentosPrevios != null && intentosPrevios > 0;

        LocalDateTime ahora = LocalDateTime.now();

        GastoRecurrente gasto = ejecucion.getGastoRecurrente();
        if (ejecucion.getSobre() != null) {
            entityManager.refresh(ejecucion.getSobre());
        }

        movimientoService.registrarEjecucionGastoRecurrente(
                ejecucion,
                fechaEjecucion
        );

        Optional<Movimiento> movimientoEncontrado =
                movimientoRepository.findByGastoRecurrente_IdAndPeriodoRecurrente(
                        gasto.getId(),
                        ejecucion.getPeriodo()
                );

        if (movimientoEncontrado.isEmpty()) {
            throw new IllegalStateException(
                    "No se encontró el movimiento de la ejecución del gasto recurrente."
            );
        }

        Movimiento movimiento = movimientoEncontrado.get();

        ejecucion.setMovimiento(movimiento);
        ejecucion.setEstado(
                EstadoGastoRecurrenteEjecucion.EJECUTADO
        );

        ejecucion.setNumeroIntentos(
                (intentosPrevios == null ? 0 : intentosPrevios) + 1
        );

        ejecucion.setFechaUltimoIntento(ahora);
        ejecucion.setFechaEjecucion(ahora);
        ejecucion.setUltimoError(null);

        ejecucionRepository.save(ejecucion);

        GastoRecurrenteEjecucionIntento intento =
                new GastoRecurrenteEjecucionIntento();

        intento.setEjecucion(ejecucion);
        intento.setFechaIntento(ahora);
        intento.setResultado(
                ResultadoGastoRecurrenteIntento.EJECUTADO
        );
        intento.setError(null);

        intentoRepository.save(intento);

        if (gastoRecuperado) {

            List<GastoRecurrenteEjecucionIntento> intentosAnteriores =
                    intentoRepository.findAllByEjecucion_IdOrderByFechaIntentoAsc(
                            ejecucionId
                    );

            long fallosPrevios = intentosAnteriores.stream()
                    .filter(i -> i.getResultado()
                            == ResultadoGastoRecurrenteIntento.FALLIDO)
                    .count();

            String nombreGasto = ejecucion.getNombre();

            if (nombreGasto == null || nombreGasto.isBlank()) {
                nombreGasto = "Gasto recurrente";
            }

            String mensaje = "El gasto recurrente «"
                    + nombreGasto
                    + "» se ha ejecutado correctamente después de "
                    + fallosPrevios
                    + " intento(s) fallido(s).";

            notificacionService.registrarNotificacionGasto(
                    ejecucion,
                    intento,
                    TipoNotificacion.GASTO_RECURRENTE_RECUPERADO,
                    "Gasto recurrente ejecutado",
                    mensaje
            );
        }

        return true;
    }
}
