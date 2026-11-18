
package com.example.demo.gasto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.demo.usuario.BloqueoFinancieroUsuario;

@Service
public class GastoRecurrenteEjecucionService {

    private static final Logger logger =
            LoggerFactory.getLogger(GastoRecurrenteEjecucionService.class);

    private final GastoRepository gastoRepository;
    private final GastoRecurrenteEjecucionRepository ejecucionRepository;
    private final GastoRecurrenteEjecucionIntentoService intentoService;
    private final GastoRecurrenteEjecucionFalloService falloService;
    private final BloqueoFinancieroUsuario bloqueoFinanciero;
    private final TransactionTemplate transaccion;

    public GastoRecurrenteEjecucionService(
            GastoRepository gastoRepository,
            GastoRecurrenteEjecucionRepository ejecucionRepository,
            GastoRecurrenteEjecucionIntentoService intentoService,
            GastoRecurrenteEjecucionFalloService falloService,
            BloqueoFinancieroUsuario bloqueoFinanciero,
            PlatformTransactionManager gestorTransacciones) {

        this.gastoRepository = gastoRepository;
        this.ejecucionRepository = ejecucionRepository;
        this.intentoService = intentoService;
        this.falloService = falloService;
        this.bloqueoFinanciero = bloqueoFinanciero;
        this.transaccion = new TransactionTemplate(gestorTransacciones);
    }

    @Transactional(propagation = Propagation.NEVER)
    public int generarObligaciones(LocalDate fechaActual) {
        int obligacionesCreadas = 0;
        for (Long usuarioId : gastoRepository.buscarUsuariosConGastosActivos()) {
            obligacionesCreadas += transaccion.execute(
                    estado -> generarObligacionesDelUsuario(usuarioId, fechaActual));
        }
        return obligacionesCreadas;
    }

    private int generarObligacionesDelUsuario(Long usuarioId, LocalDate fechaActual) {

        bloqueoFinanciero.bloquear(usuarioId);
        List<GastoRecurrente> gastos =
                gastoRepository.buscarGastosActivosOrdenados(usuarioId);

        int obligacionesCreadas = 0;

        YearMonth mesActual = YearMonth.from(fechaActual);

        for (GastoRecurrente gasto : gastos) {

            LocalDateTime fechaCreacion = gasto.getFechaCreacion();

            if (fechaCreacion == null) {
                continue;
            }

            LocalDate diaCreacion = fechaCreacion.toLocalDate();

            YearMonth primerMes = YearMonth.from(diaCreacion);

            for (YearMonth periodo = primerMes;
                    !periodo.isAfter(mesActual);
                    periodo = periodo.plusMonths(1)) {

                LocalDate fechaProgramada =
                        calcularFechaProgramada(periodo, gasto.getDiaMes());

                if (fechaProgramada.isBefore(diaCreacion)) {
                    continue;
                }

                if (fechaProgramada.isAfter(fechaActual)) {
                    continue;
                }

                boolean yaExiste = ejecucionRepository
                        .findByGastoRecurrente_IdAndPeriodo(
                                gasto.getId(),
                                periodo.atDay(1))
                        .isPresent();

                if (yaExiste) {
                    continue;
                }

                GastoRecurrenteEjecucion ejecucion =
                        new GastoRecurrenteEjecucion();

                ejecucion.setGastoRecurrente(gasto);
                ejecucion.setPeriodo(periodo.atDay(1));
                ejecucion.setFechaProgramada(fechaProgramada);
                ejecucion.setNombre(gasto.getNombre());
                ejecucion.setImporte(gasto.getImporte());
                ejecucion.setSobre(gasto.getSobre());
                ejecucion.setEstado(
                        EstadoGastoRecurrenteEjecucion.PENDIENTE);
                ejecucion.setNumeroIntentos(0);

                ejecucionRepository.save(ejecucion);

                obligacionesCreadas++;
            }
        }

        return obligacionesCreadas;
    }

    // Cada intento termina su transacción antes de registrar el fallo en otra.
    @Transactional(propagation = Propagation.NEVER)
    public int procesarEjecucionesPendientes(LocalDate fechaActual) {

        List<GastoRecurrenteEjecucion> pendientes =
                ejecucionRepository.buscarEjecucionesPendientes(
                        EstadoGastoRecurrenteEjecucion.PENDIENTE,
                        fechaActual);

        int ejecucionesRealizadas = 0;

        for (GastoRecurrenteEjecucion ejecucion : pendientes) {

            Long ejecucionId = ejecucion.getId();

            try {

                boolean ejecutada = intentoService.intentarEjecutar(
                        ejecucionId,
                        fechaActual);

                if (ejecutada) {
                    ejecucionesRealizadas++;
                }

            } catch (Exception e) {

                try {
                    falloService.registrarIntentoFallido(
                            ejecucionId,
                            e.getMessage());

                } catch (Exception errorRegistro) {

                    logger.error(
                            "No se pudo registrar el intento fallido de la obligación recurrente {}",
                            ejecucionId,
                            errorRegistro);
                }

                logger.error(
                        "Error al procesar la obligación recurrente {}. Se continuará con las siguientes.",
                        ejecucionId,
                        e);
            }
        }

        return ejecucionesRealizadas;
    }

    private LocalDate calcularFechaProgramada(
            YearMonth periodo,
            Short diaConfigurado) {

        int diaReal = Math.min(
                diaConfigurado.intValue(),
                periodo.lengthOfMonth());

        return periodo.atDay(diaReal);
    }
}
