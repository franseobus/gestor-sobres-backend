
package com.example.demo.presupuesto;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.demo.presupuesto.dto.AsignarPresupuestoRequest;
import com.example.demo.sobre.Sobre;
import com.example.demo.sobre.SobreRepository;
import com.example.demo.usuario.BloqueoFinancieroUsuario;

@Service
public class AsignacionMensualService {

    private final SobreRepository sobreRepository;
    private final MovimientoPresupuestoService movimientoPresupuestoService;
    private final BloqueoFinancieroUsuario bloqueoFinanciero;

    public AsignacionMensualService(
            SobreRepository sobreRepository,
            MovimientoPresupuestoService movimientoPresupuestoService,
            BloqueoFinancieroUsuario bloqueoFinanciero) {
        this.sobreRepository = sobreRepository;
        this.movimientoPresupuestoService = movimientoPresupuestoService;
        this.bloqueoFinanciero = bloqueoFinanciero;
    }

    @Transactional
    public void procesarAsignacionesMensuales(Long usuarioId) {

        bloqueoFinanciero.bloquear(usuarioId);
        YearMonth periodoActual = YearMonth.now();
        String periodo = periodoActual.toString();

        List<Sobre> sobres = sobreRepository
                .findAllByUsuario_IdAndActivoTrueOrderByPrioridadAscIdAsc(usuarioId);

        for (Sobre sobre : sobres) {

            if (sobre.getPresupuestoMensual().compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }

            if (!periodo.equals(sobre.getPeriodoAsignacion())) {
                sobre.setPeriodoAsignacion(periodo);
                sobre.setImporteAsignadoPeriodo(BigDecimal.ZERO);
            }

            BigDecimal pendiente = sobre.getPresupuestoMensual()
                    .subtract(sobre.getImporteAsignadoPeriodo());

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

            AsignarPresupuestoRequest request = new AsignarPresupuestoRequest(
                    sobre.getId(),
                    importeAsignar,
                    "Asignación mensual " + periodo
            );

            movimientoPresupuestoService.asignar(usuarioId, request);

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

        String periodoActual = YearMonth.now().toString();

        // Si el periodo almacenado no es el actual,
        // comenzamos a contar las asignaciones desde cero.
        if (!periodoActual.equals(sobre.getPeriodoAsignacion())) {
            sobre.setPeriodoAsignacion(periodoActual);
            sobre.setImporteAsignadoPeriodo(BigDecimal.ZERO);
        }

        // Guardamos el nuevo presupuesto mensual.
        // No retiramos dinero aunque lo ya asignado supere el nuevo presupuesto.
        sobre.setPresupuestoMensual(nuevoPresupuesto);
        sobreRepository.save(sobre);

        // Recalculamos las asignaciones pendientes de todos los sobres,
        // respetando su prioridad.
        procesarAsignacionesMensuales(usuarioId);
    }
}

