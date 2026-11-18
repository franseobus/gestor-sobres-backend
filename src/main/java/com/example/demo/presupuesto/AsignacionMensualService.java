
package com.example.demo.presupuesto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.demo.sobre.Sobre;
import com.example.demo.sobre.SobreRepository;
import com.example.demo.usuario.BloqueoFinancieroUsuario;

@Service
public class AsignacionMensualService {

    private final SobreRepository sobreRepository;
    private final MovimientoPresupuestoRepository movimientoPresupuestoRepository;
    private final MovimientoPresupuestoService movimientoPresupuestoService;
    private final BloqueoFinancieroUsuario bloqueoFinanciero;

    public AsignacionMensualService(
            SobreRepository sobreRepository,
            MovimientoPresupuestoRepository movimientoPresupuestoRepository,
            MovimientoPresupuestoService movimientoPresupuestoService,
            BloqueoFinancieroUsuario bloqueoFinanciero) {
        this.sobreRepository = sobreRepository;
        this.movimientoPresupuestoRepository = movimientoPresupuestoRepository;
        this.movimientoPresupuestoService = movimientoPresupuestoService;
        this.bloqueoFinanciero = bloqueoFinanciero;
    }

    @Transactional
    public void procesarAsignacionesMensuales(Long usuarioId) {

        bloqueoFinanciero.bloquear(usuarioId);
        procesarAsignacionesMensuales(usuarioId, LocalDate.now());
    }

    private void procesarAsignacionesMensuales(Long usuarioId, LocalDate fecha) {

        YearMonth periodoActual = YearMonth.from(fecha);
        String periodo = periodoActual.toString();
        LocalDate desde = periodoActual.atDay(1);
        LocalDate hasta = desde.plusMonths(1);

        // El cálculo también debe ver los apuntes y sobres guardados por el llamador.
        movimientoPresupuestoRepository.flush();
        List<Sobre> sobres = sobreRepository
                .findAllByUsuario_IdAndActivoTrueOrderByPrioridadAscIdAsc(usuarioId);

        for (Sobre sobre : sobres) {

            if (sobre.getPresupuestoMensual().compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }

            prepararSeguimientoAutomatico(sobre, periodo);
            BigDecimal destinado = movimientoPresupuestoRepository.calcularImporteDestinadoAlSobre(
                    usuarioId, sobre.getId(), desde, hasta);
            BigDecimal pendiente = sobre.getPresupuestoMensual().subtract(destinado).max(BigDecimal.ZERO);

            if (pendiente.compareTo(BigDecimal.ZERO) <= 0) {
                sobreRepository.save(sobre);
                continue;
            }

            BigDecimal sinAsignar = movimientoPresupuestoService
                    .consultarSaldoSinAsignar(usuarioId);

            if (sinAsignar.compareTo(BigDecimal.ZERO) <= 0) {
                sobreRepository.save(sobre);
                continue;
            }

            BigDecimal importeAsignar = pendiente.min(sinAsignar);

            movimientoPresupuestoService.asignarMensualmente(usuarioId, sobre.getId(), importeAsignar, fecha);

            // Los campos existentes conservan el seguimiento de las asignaciones automáticas.
            sobre.setImporteAsignadoPeriodo(
                    sobre.getImporteAsignadoPeriodo().add(importeAsignar)
            );

            sobreRepository.save(sobre);
        }
    }

    @Transactional
    public void actualizarPresupuestoMensual(
            Long usuarioId,
            Long sobreId,
            BigDecimal nuevoPresupuesto) {

        bloqueoFinanciero.bloquear(usuarioId);
        Sobre sobre = sobreRepository.findByIdAndUsuario_Id(sobreId, usuarioId)
                .orElseThrow(() -> new IllegalArgumentException("Sobre no encontrado"));

        LocalDate fecha = LocalDate.now();
        prepararSeguimientoAutomatico(sobre, YearMonth.from(fecha).toString());

        // Guardamos el nuevo presupuesto mensual.
        // No retiramos dinero aunque lo ya asignado supere el nuevo presupuesto.
        sobre.setPresupuestoMensual(nuevoPresupuesto);
        sobreRepository.save(sobre);

        // Recalculamos las asignaciones pendientes de todos los sobres,
        // respetando su prioridad.
        procesarAsignacionesMensuales(usuarioId, fecha);
    }

    private void prepararSeguimientoAutomatico(Sobre sobre, String periodo) {
        if (!periodo.equals(sobre.getPeriodoAsignacion())) {
            sobre.setPeriodoAsignacion(periodo);
            sobre.setImporteAsignadoPeriodo(BigDecimal.ZERO);
        }
    }
}

