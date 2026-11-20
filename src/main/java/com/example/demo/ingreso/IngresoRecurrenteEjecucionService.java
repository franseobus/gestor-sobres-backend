
package com.example.demo.ingreso;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.demo.recurrente.ClaveObligacion;
import com.example.demo.recurrente.CorteRecurrente;
import com.example.demo.recurrente.DiagnosticoFalloRecurrente;
import com.example.demo.temporal.TiempoNegocio;
import com.example.demo.usuario.BloqueoFinancieroUsuario;

import jakarta.persistence.EntityManager;

@Service
public class IngresoRecurrenteEjecucionService {

    private static final Logger logger =
            LoggerFactory.getLogger(IngresoRecurrenteEjecucionService.class);

    private final IngresoRepository ingresoRepository;
    private final IngresoRecurrenteEjecucionRepository ejecucionRepository;
    private final IngresoRecurrenteEjecucionIntentoService intentoService;
    private final IngresoRecurrenteEjecucionFalloService falloService;
    private final BloqueoFinancieroUsuario bloqueoFinanciero;
    private final EntityManager entityManager;
    private final TransactionTemplate transaccion;
    private final TiempoNegocio tiempo;

    public IngresoRecurrenteEjecucionService(
            IngresoRepository ingresoRepository,
            IngresoRecurrenteEjecucionRepository ejecucionRepository,
            IngresoRecurrenteEjecucionIntentoService intentoService,
            IngresoRecurrenteEjecucionFalloService falloService,
            BloqueoFinancieroUsuario bloqueoFinanciero,
            EntityManager entityManager,
            PlatformTransactionManager gestorTransacciones,
            TiempoNegocio tiempo) {
        this.tiempo = tiempo;

        this.ingresoRepository = ingresoRepository;
        this.ejecucionRepository = ejecucionRepository;
        this.intentoService = intentoService;
        this.falloService = falloService;
        this.bloqueoFinanciero = bloqueoFinanciero;
        this.entityManager = entityManager;
        this.transaccion = new TransactionTemplate(gestorTransacciones);
    }

    /**
     * Crea la obligación inicial de un ingreso recurrente recién creado.
     *
     * La obligación representa la mensualidad del mes actual,
     * aunque el ingreso se haya configurado después del día 1.
     *
     * Participa en la transacción que guarda la configuración del ingreso.
     *
     * @return identificador de la obligación creada o existente
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Long generarObligacionInicial(
            Long ingresoId,
            LocalDate fechaActual) {

        Long usuarioId = ingresoRepository.buscarUsuarioId(ingresoId)
                .orElseThrow(() -> new IllegalStateException(
                        "No se encontró el ingreso recurrente para generar su obligación."));
        bloqueoFinanciero.bloquear(usuarioId);
        IngresoRecurrente ingreso = ingresoRepository.findById(ingresoId)
                .orElseThrow(() -> new IllegalStateException(
                        "No se encontró el ingreso recurrente para generar su obligación."));
        // Carga la fecha de creación generada por PostgreSQL para el DTO del alta.
        entityManager.refresh(ingreso);

        LocalDate periodo = YearMonth.from(fechaActual).atDay(1);

        var ejecucionExistente =
                ejecucionRepository.findByIngresoRecurrente_IdAndPeriodo(
                        ingresoId,
                        periodo);

        if (ejecucionExistente.isPresent()) {
            return ejecucionExistente.get().getId();
        }

        IngresoRecurrenteEjecucion ejecucion =
                new IngresoRecurrenteEjecucion();

        ejecucion.setIngresoRecurrente(ingreso);
        ejecucion.setPeriodo(periodo);
        ejecucion.setFechaProgramada(fechaActual);
        ejecucion.setNombre(ingreso.getNombre());
        ejecucion.setImporte(ingreso.getImporte());
        ejecucion.setEstado(
                EstadoIngresoRecurrenteEjecucion.PENDIENTE);
        ejecucion.setNumeroIntentos(0);

        IngresoRecurrenteEjecucion guardada =
                ejecucionRepository.save(ejecucion);

        ejecucionRepository.flush();

        return guardada.getId();
    }

    /**
     * Intenta ejecutar exclusivamente la obligación inicial
     * de un ingreso recién creado.
     *
     * Si falla, registra el intento y la notificación correspondiente,
     * pero no propaga el error al proceso de creación del ingreso.
     *
     * @return true si se ha ejecutado correctamente
     */
    @Transactional(propagation = Propagation.NEVER)
    public boolean procesarEjecucionInicial(
            Long ejecucionId,
            LocalDate fechaEjecucion) {

        try {

            return intentoService.intentarEjecutar(
                    ejecucionId,
                    fechaEjecucion);

        } catch (Exception ex) {
            var fechaIntento = tiempo.instante();
            DiagnosticoFalloRecurrente.registrar(logger, "ejecucion_ingreso_inicial", ejecucionId, ex);

            try {

                falloService.registrarIntentoFallido(ejecucionId, fechaIntento);

            } catch (Exception falloEx) {

                DiagnosticoFalloRecurrente.registrar(logger, "registro_fallo_ingreso_inicial", ejecucionId, falloEx);
            }

            return false;
        }
    }

    /**
     * Genera las obligaciones mensuales que ya deberían existir.
     *
     * No genera obligaciones para ingresos desactivados.
     * Las obligaciones ya generadas se conservan aunque el ingreso
     * recurrente se modifique o desactive posteriormente.
     */
    @Transactional(propagation = Propagation.NEVER)
    public int generarObligaciones(LocalDate fechaActual) {
        int obligacionesCreadas = 0;
        for (Long usuarioId : ingresoRepository.buscarUsuariosConIngresosActivos()) {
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
        var ingresos = ingresoRepository.buscarIngresosActivosOrdenados(usuarioId);
        var existentes = cargarClavesActivas(usuarioId, ingresos, fechaActual);

        int obligacionesCreadas = 0;
        for (IngresoRecurrente ingreso : ingresos) {
            obligacionesCreadas += generarVencidas(ingreso, fechaActual, existentes);
        }
        if (obligacionesCreadas > 0) {
            ejecucionRepository.flush();
        }
        return obligacionesCreadas;
    }

    /** Materializa los vencimientos de la configuración bajo el bloqueo financiero del llamador. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void materializarVencidas(IngresoRecurrente ingreso, LocalDate fechaActual) {
        if (ingreso.isActivo()) {
            LocalDate inicio = ingreso.inicioDeVencimientosAcreditado();
            Set<ClaveObligacion> existentes = inicio == null || inicio.isAfter(fechaActual)
                    ? Set.of()
                    : new HashSet<>(ejecucionRepository.buscarClavesDeConfiguracion(ingreso.getId(),
                            inicio.withDayOfMonth(1), fechaActual.withDayOfMonth(1)));
            if (generarVencidas(ingreso, fechaActual, existentes) > 0) {
                ejecucionRepository.flush();
            }
        }
    }

    private Set<ClaveObligacion> cargarClavesActivas(
            Long usuarioId, List<IngresoRecurrente> configuraciones, LocalDate fechaActual) {
        var desde = configuraciones.stream().map(IngresoRecurrente::inicioDeVencimientosAcreditado)
                .filter(Objects::nonNull).min(Comparator.naturalOrder());
        if (desde.isEmpty() || desde.get().isAfter(fechaActual)) {
            return Set.of();
        }
        return new HashSet<>(ejecucionRepository.buscarClavesActivasDelUsuario(usuarioId,
                desde.get().withDayOfMonth(1), fechaActual.withDayOfMonth(1)));
    }

    private int generarVencidas(IngresoRecurrente ingreso, LocalDate fechaActual, Set<ClaveObligacion> existentes) {
        LocalDate inicio = ingreso.inicioDeVencimientosAcreditado();
        if (!ingreso.isActivo() || inicio == null) {
            return 0;
        }

        YearMonth mesActual = YearMonth.from(fechaActual);
        int obligacionesCreadas = 0;

        YearMonth primerMes = YearMonth.from(inicio);

        for (YearMonth periodo = primerMes;
                !periodo.isAfter(mesActual);
                periodo = periodo.plusMonths(1)) {

            LocalDate fechaProgramada = periodo.atDay(1);

            if (fechaProgramada.isBefore(inicio)) {
                continue;
            }

            if (fechaProgramada.isAfter(fechaActual)) {
                continue;
            }

            if (existentes.contains(new ClaveObligacion(ingreso.getId(), periodo.atDay(1)))) {
                continue;
            }

            IngresoRecurrenteEjecucion ejecucion =
                    new IngresoRecurrenteEjecucion();

            ejecucion.setIngresoRecurrente(ingreso);
            ejecucion.setPeriodo(periodo.atDay(1));
            ejecucion.setFechaProgramada(fechaProgramada);
            ejecucion.setNombre(ingreso.getNombre());
            ejecucion.setImporte(ingreso.getImporte());
            ejecucion.setEstado(
                    EstadoIngresoRecurrenteEjecucion.PENDIENTE);
            ejecucion.setNumeroIntentos(0);

            ejecucionRepository.save(ejecucion);

            obligacionesCreadas++;
        }

        return obligacionesCreadas;
    }

    /**
     * Intenta ejecutar todas las obligaciones pendientes cuya fecha
     * programada ya ha llegado.
     */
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
                        EstadoIngresoRecurrenteEjecucion.PENDIENTE,
                        fechaActual);

        int ejecucionesCorrectas = 0;

        for (Long ejecucionId : pendientes) {
            try {
                boolean ejecutado = corte == null
                        ? intentoService.intentarEjecutar(ejecucionId, fechaActual)
                        : intentoService.intentarEjecutarDelCiclo(ejecucionId, corte);
                if (ejecutado) {
                    ejecucionesCorrectas++;
                }
            } catch (CorteRecurrente.CambioDeDia cambio) {
                throw cambio;
            } catch (RuntimeException ex) {
                var fechaIntento = tiempo.instante();
                DiagnosticoFalloRecurrente.registrar(logger, "ejecucion_ingreso", ejecucionId, ex);
                // El intento ya terminó su transacción. El registro de fallo usa otra.
                try {
                    falloService.registrarIntentoFallido(ejecucionId, fechaIntento);
                } catch (RuntimeException falloEx) {
                    DiagnosticoFalloRecurrente.registrar(logger, "registro_fallo_ingreso", ejecucionId, falloEx);
                }
                if (usuarioId != null) {
                    throw ex;
                }
            }
        }

        return ejecucionesCorrectas;
    }
}

