
package com.example.demo;

import java.time.LocalDate;
import java.time.ZoneId;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.example.demo.gasto.GastoRecurrenteEjecucionService;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionService;
import com.example.demo.presupuesto.AsignacionMensualService;
import com.example.demo.usuario.Usuario;
import com.example.demo.usuario.UsuarioRepository;

/**
 * Pendiente de A5: un fallo de generación puede omitir la ejecución de esa fase en el ciclo
 * actual, aunque ya se hayan confirmado obligaciones de otros usuarios.
 */
@Component
@Profile("!test")
public class EjecucionRecurrentesOrquestador {

    private static final Logger logger =
            LoggerFactory.getLogger(EjecucionRecurrentesOrquestador.class);

    private static final ZoneId ZONA_HORARIA =
            ZoneId.of("Europe/Madrid");

    private final IngresoRecurrenteEjecucionService ingresoService;
    private final AsignacionMensualService asignacionService;
    private final GastoRecurrenteEjecucionService gastoService;
    private final UsuarioRepository usuarioRepository;

    public EjecucionRecurrentesOrquestador(
            IngresoRecurrenteEjecucionService ingresoService,
            AsignacionMensualService asignacionService,
            GastoRecurrenteEjecucionService gastoService,
            UsuarioRepository usuarioRepository) {

        this.ingresoService = ingresoService;
        this.asignacionService = asignacionService;
        this.gastoService = gastoService;
        this.usuarioRepository = usuarioRepository;
    }

    /**
     * Recupera las obligaciones vencidas al arrancar la aplicación.
     *
     * Orden:
     * 1. Ingresos recurrentes.
     * 2. Asignaciones mensuales.
     * 3. Gastos recurrentes.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void recuperarObligacionesAlArrancar() {

        LocalDate fechaActual = LocalDate.now(ZONA_HORARIA);

        logger.info(
                "Iniciando recuperación de obligaciones recurrentes. Fecha: {}",
                fechaActual);

        procesarIngresos(fechaActual);

        // Al arrancar, también comprobamos las asignaciones del mes actual.
        procesarAsignaciones();

        procesarGastos(fechaActual);

        logger.info("Recuperación de obligaciones recurrentes finalizada.");
    }

    /**
     * Procesa diariamente las obligaciones recurrentes.
     *
     * El día 1 se ejecutan las asignaciones entre los ingresos
     * y los gastos para garantizar el orden establecido.
     */
    @Scheduled(cron = "0 0 0 * * *", zone = "Europe/Madrid")
    public void procesarObligacionesDiarias() {

        LocalDate fechaActual = LocalDate.now(ZONA_HORARIA);

        logger.info(
                "Iniciando procesamiento diario de obligaciones recurrentes. Fecha: {}",
                fechaActual);

        // 1. Generar y ejecutar ingresos recurrentes.
        procesarIngresos(fechaActual);

        // 2. El día 1 se realizan las asignaciones mensuales.
        if (fechaActual.getDayOfMonth() == 1) {
            procesarAsignaciones();
        }

        // 3. Generar y ejecutar gastos recurrentes.
        procesarGastos(fechaActual);

        logger.info("Procesamiento diario de obligaciones recurrentes finalizado.");
    }

    private void procesarIngresos(LocalDate fechaActual) {

        try {

            int generadas = ingresoService.generarObligaciones(fechaActual);

            logger.info(
                    "Obligaciones de ingresos recurrentes generadas: {}",
                    generadas);

            int ejecutadas = ingresoService
                    .procesarEjecucionesPendientes(fechaActual);

            logger.info(
                    "Obligaciones de ingresos recurrentes ejecutadas: {}",
                    ejecutadas);

        } catch (Exception e) {

            logger.error(
                    "Error durante el procesamiento de ingresos recurrentes.",
                    e);
        }
    }

    private void procesarAsignaciones() {

        logger.info("Iniciando procesamiento de asignaciones mensuales.");

        for (Usuario usuario : usuarioRepository.findAll()) {

            try {

                asignacionService.procesarAsignacionesMensuales(
                        usuario.getId());

            } catch (Exception e) {

                logger.error(
                        "Error al procesar las asignaciones mensuales del usuario {}",
                        usuario.getId(),
                        e);
            }
        }

        logger.info("Procesamiento de asignaciones mensuales finalizado.");
    }

    private void procesarGastos(LocalDate fechaActual) {

        try {

            int generadas = gastoService.generarObligaciones(fechaActual);

            logger.info(
                    "Obligaciones de gastos recurrentes generadas: {}",
                    generadas);

            int ejecutadas = gastoService
                    .procesarEjecucionesPendientes(fechaActual);

            logger.info(
                    "Obligaciones de gastos recurrentes ejecutadas: {}",
                    ejecutadas);

        } catch (Exception e) {

            logger.error(
                    "Error durante el procesamiento de gastos recurrentes.",
                    e);
        }
    }
}
