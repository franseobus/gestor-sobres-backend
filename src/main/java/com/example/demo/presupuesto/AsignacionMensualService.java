
package com.example.demo.presupuesto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.demo.exception.ConflictoDeNegocioException;
import com.example.demo.recurrente.CorteRecurrente;
import com.example.demo.sobre.Sobre;
import com.example.demo.sobre.SobreRepository;
import com.example.demo.temporal.TiempoNegocio;
import com.example.demo.usuario.BloqueoFinancieroUsuario;

@Service
public class AsignacionMensualService {

    private final SobreRepository sobreRepository;
    private final MovimientoPresupuestoRepository movimientoPresupuestoRepository;
    private final MovimientoPresupuestoService movimientoPresupuestoService;
    private final BloqueoFinancieroUsuario bloqueoFinanciero;
    private final TiempoNegocio tiempo;

    public AsignacionMensualService(
            SobreRepository sobreRepository,
            MovimientoPresupuestoRepository movimientoPresupuestoRepository,
            MovimientoPresupuestoService movimientoPresupuestoService,
            BloqueoFinancieroUsuario bloqueoFinanciero,
            TiempoNegocio tiempo) {
        this.tiempo = tiempo;
        this.sobreRepository = sobreRepository;
        this.movimientoPresupuestoRepository = movimientoPresupuestoRepository;
        this.movimientoPresupuestoService = movimientoPresupuestoService;
        this.bloqueoFinanciero = bloqueoFinanciero;
    }

    @Transactional
    public void procesarAsignacionesMensuales(Long usuarioId) {

        bloqueoFinanciero.bloquear(usuarioId);
        aplicarAsignaciones(usuarioId, tiempo.hoy());
    }

    @Transactional
    public void procesarAsignacionesDelCiclo(Long usuarioId, CorteRecurrente corte) {
        bloqueoFinanciero.bloquear(usuarioId);
        corte.validar(tiempo.hoy());
        aplicarAsignaciones(usuarioId, corte.fecha());
    }

    /** Recibe el día capturado en la transacción y bajo el bloqueo financiero del llamador. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void procesarAsignacionesConFecha(Long usuarioId, LocalDate fecha) {
        bloqueoFinanciero.bloquear(usuarioId);
        aplicarAsignaciones(usuarioId, fecha);
    }

    private void aplicarAsignaciones(Long usuarioId, LocalDate fecha) {
        YearMonth periodoActual = YearMonth.from(fecha);
        String periodo = periodoActual.toString();
        LocalDate desde = periodoActual.atDay(1);
        LocalDate hasta = desde.plusMonths(1);

        // El cálculo también debe ver los apuntes y sobres guardados por el llamador.
        movimientoPresupuestoRepository.flush();
        var sobres = sobreRepository.findAllByUsuario_IdAndActivoTrueOrderByPrioridadAscIdAsc(usuarioId).stream()
                .filter(sobre -> sobre.getPresupuestoMensual().signum() > 0)
                .toList();
        if (sobres.isEmpty()) {
            return;
        }

        var destinados = movimientoPresupuestoRepository.buscarImportesDestinados(usuarioId, desde, hasta).stream()
                .collect(Collectors.toMap(MovimientoPresupuestoRepository.ImporteDestinado::getSobreId,
                        MovimientoPresupuestoRepository.ImporteDestinado::getImporte));
        Map<Sobre, BigDecimal> pendientes = new LinkedHashMap<>();
        for (Sobre sobre : sobres) {
            prepararSeguimientoAutomatico(sobre, periodo);
            BigDecimal destinado = destinados.getOrDefault(sobre.getId(), BigDecimal.ZERO);
            BigDecimal pendiente = sobre.getPresupuestoMensual().subtract(destinado);
            if (pendiente.signum() > 0) {
                pendientes.put(sobre, pendiente);
            }
        }

        var asignados = movimientoPresupuestoService.repartirAsignacionMensual(usuarioId, pendientes, fecha);
        for (Sobre sobre : pendientes.keySet()) {
            BigDecimal importe = asignados.get(sobre.getId());
            if (importe != null) {
                sobre.setImporteAsignadoPeriodo(sobre.getImporteAsignadoPeriodo().add(importe));
            }
        }
        // Hibernate persiste el seguimiento de los sobres gestionados en esta transacción.
    }

    @Transactional
    public void actualizarPresupuestoMensual(
            Long usuarioId,
            Long sobreId,
            BigDecimal nuevoPresupuesto) {
        actualizarPresupuestoMensual(usuarioId, sobreId, nuevoPresupuesto, null);
    }

    @Transactional
    public void actualizarPresupuestoMensual(
            Long usuarioId, Long sobreId, BigDecimal nuevoPresupuesto, LocalDate fechaDelegada) {

        bloqueoFinanciero.bloquear(usuarioId);
        LocalDate fecha = fechaDelegada == null ? tiempo.hoy() : fechaDelegada;
        Sobre sobre = sobreRepository.findByIdAndUsuario_Id(sobreId, usuarioId)
                .orElseThrow(() -> new ConflictoDeNegocioException("Sobre no encontrado"));

        prepararSeguimientoAutomatico(sobre, YearMonth.from(fecha).toString());

        // Guardamos el nuevo presupuesto mensual.
        // No retiramos dinero aunque lo ya asignado supere el nuevo presupuesto.
        sobre.setPresupuestoMensual(nuevoPresupuesto);
        sobreRepository.save(sobre);

        // Recalculamos las asignaciones pendientes de todos los sobres,
        // respetando su prioridad.
        aplicarAsignaciones(usuarioId, fecha);
    }

    private void prepararSeguimientoAutomatico(Sobre sobre, String periodo) {
        if (!periodo.equals(sobre.getPeriodoAsignacion())) {
            sobre.setPeriodoAsignacion(periodo);
            sobre.setImporteAsignadoPeriodo(BigDecimal.ZERO);
        }
    }
}

