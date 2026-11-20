
package com.example.demo.gasto;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.demo.recurrente.CorteRecurrente;
import com.example.demo.recurrente.DiagnosticoFalloRecurrente;
import com.example.demo.recurrente.MotivoFalloRecurrente;
import com.example.demo.temporal.TiempoNegocio;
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
    private final TiempoNegocio tiempo;

    public GastoRecurrenteEjecucionService(
            GastoRepository gastoRepository,
            GastoRecurrenteEjecucionRepository ejecucionRepository,
            GastoRecurrenteEjecucionIntentoService intentoService,
            GastoRecurrenteEjecucionFalloService falloService,
            BloqueoFinancieroUsuario bloqueoFinanciero,
            PlatformTransactionManager gestorTransacciones,
            TiempoNegocio tiempo) {
        this.tiempo = tiempo;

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
            obligacionesCreadas += generarObligaciones(usuarioId, fechaActual);
        }
        return obligacionesCreadas;
    }

    @Transactional(propagation = Propagation.NEVER)
    public int generarObligaciones(Long usuarioId, LocalDate fechaActual) {
        return transaccion.execute(
                estado -> generarObligacionesDelUsuario(usuarioId, fechaActual, null));
    }

    @Transactional(propagation = Propagation.NEVER)
    public int generarObligacionesDelCiclo(Long usuarioId, CorteRecurrente corte) {
        return transaccion.execute(
                estado -> generarObligacionesDelUsuario(usuarioId, corte.fecha(), corte));
    }

    private int generarObligacionesDelUsuario(Long usuarioId, LocalDate fechaActual, CorteRecurrente corte) {

        bloqueoFinanciero.bloquear(usuarioId);
        if (corte != null) {
            corte.validar(tiempo.hoy());
        }
        List<GastoRecurrente> gastos =
                gastoRepository.buscarGastosActivosOrdenados(usuarioId);

        int obligacionesCreadas = 0;

        for (GastoRecurrente gasto : gastos) {
            obligacionesCreadas += generarVencidas(gasto, fechaActual);
        }

        return obligacionesCreadas;
    }

    /** Materializa los vencimientos de la configuración bajo el bloqueo financiero del llamador. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void materializarVencidas(GastoRecurrente gasto, LocalDate fechaActual) {
        generarVencidas(gasto, fechaActual);
    }

    private int generarVencidas(GastoRecurrente gasto, LocalDate fechaActual) {
        LocalDate inicio = gasto.inicioDeVencimientosAcreditado();
        if (!gasto.isActivo() || inicio == null) {
            return 0;
        }

        YearMonth mesActual = YearMonth.from(fechaActual);
        int obligacionesCreadas = 0;

        YearMonth primerMes = YearMonth.from(inicio);

        for (YearMonth periodo = primerMes;
                !periodo.isAfter(mesActual);
                periodo = periodo.plusMonths(1)) {

            LocalDate fechaProgramada =
                    calcularFechaProgramada(periodo, gasto.getDiaMes());

            if (fechaProgramada.isBefore(inicio)) {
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

        return obligacionesCreadas;
    }

    // Cada intento termina su transacción antes de registrar el fallo en otra.
    @Transactional(propagation = Propagation.NEVER)
    public int procesarEjecucionesPendientes(LocalDate fechaActual) {
        return procesarEjecucionesPendientes(null, fechaActual);
    }

    @Transactional(propagation = Propagation.NEVER)
    public int procesarEjecucionesPendientes(Long usuarioId, LocalDate fechaActual) {
        return procesarPendientes(usuarioId, fechaActual, null);
    }

    @Transactional(propagation = Propagation.NEVER)
    public int procesarPendientesDelCiclo(Long usuarioId, CorteRecurrente corte) {
        return procesarPendientes(usuarioId, corte.fecha(), corte);
    }

    private int procesarPendientes(Long usuarioId, LocalDate fechaActual, CorteRecurrente corte) {
        List<Long> pendientes =
                ejecucionRepository.buscarIdsEjecucionesPendientes(
                        usuarioId,
                        EstadoGastoRecurrenteEjecucion.PENDIENTE,
                        fechaActual);

        int ejecucionesRealizadas = 0;

        for (Long ejecucionId : pendientes) {
            try {
                boolean ejecutado = corte == null
                        ? intentoService.intentarEjecutar(ejecucionId, fechaActual)
                        : intentoService.intentarEjecutarDelCiclo(ejecucionId, corte);
                if (ejecutado) {
                    ejecucionesRealizadas++;
                }
            } catch (CorteRecurrente.CambioDeDia cambio) {
                throw cambio;
            } catch (RuntimeException ex) {
                var fechaIntento = tiempo.instante();
                var motivo = MotivoFalloRecurrente.clasificarGasto(ex);
                boolean sinFondos = motivo == MotivoFalloRecurrente.SALDO_INSUFICIENTE;
                if (!sinFondos) {
                    DiagnosticoFalloRecurrente.registrar(logger, "ejecucion_gasto", ejecucionId, ex);
                }
                try {
                    falloService.registrarIntentoFallido(ejecucionId, motivo, fechaIntento);
                } catch (RuntimeException errorRegistro) {
                    DiagnosticoFalloRecurrente.registrar(logger, "registro_fallo_gasto", ejecucionId, errorRegistro);
                    if (usuarioId != null && sinFondos) {
                        throw errorRegistro;
                    }
                }
                if (sinFondos) {
                    logger.info("La obligación de gasto {} queda pendiente por falta de fondos", ejecucionId);
                    continue;
                }
                if (usuarioId != null) {
                    throw ex;
                }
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
