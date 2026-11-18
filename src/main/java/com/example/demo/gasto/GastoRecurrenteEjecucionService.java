
package com.example.demo.gasto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GastoRecurrenteEjecucionService {

    private static final Logger logger =
            LoggerFactory.getLogger(GastoRecurrenteEjecucionService.class);

    private final GastoRepository gastoRepository;
    private final GastoRecurrenteEjecucionRepository ejecucionRepository;
    private final GastoRecurrenteEjecucionIntentoService intentoService;
    private final GastoRecurrenteEjecucionFalloService falloService;

    public GastoRecurrenteEjecucionService(
            GastoRepository gastoRepository,
            GastoRecurrenteEjecucionRepository ejecucionRepository,
            GastoRecurrenteEjecucionIntentoService intentoService,
            GastoRecurrenteEjecucionFalloService falloService) {

        this.gastoRepository = gastoRepository;
        this.ejecucionRepository = ejecucionRepository;
        this.intentoService = intentoService;
        this.falloService = falloService;
    }

    @Transactional
    public int generarObligaciones(LocalDate fechaActual) {

        List<GastoRecurrente> gastos =
                gastoRepository.buscarTodosLosGastosActivosOrdenados();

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
