
package com.example.demo.presupuesto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.demo.movimiento.MovimientoService;
import com.example.demo.presupuesto.dto.ResumenPresupuestoResponse;
import com.example.demo.sobre.dto.SaldoSobreResponse;
import com.example.demo.sobre.Sobre;
import com.example.demo.sobre.SobreRepository;

@Service
public class ResumenPresupuestoService {

  private final MovimientoService movimientoService;
  private final MovimientoPresupuestoService movimientoPresupuestoService;
  private final SobreRepository sobreRepository;

  public ResumenPresupuestoService(
      MovimientoService movimientoService,
      MovimientoPresupuestoService movimientoPresupuestoService,
      SobreRepository sobreRepository) {

    this.movimientoService = movimientoService;
    this.movimientoPresupuestoService = movimientoPresupuestoService;
    this.sobreRepository = sobreRepository;
  }

  @Transactional(readOnly = true)
  public ResumenPresupuestoResponse consultarResumen(Long usuarioId) {

    BigDecimal saldoTotal =
        movimientoService.consultarSaldoTotal(usuarioId);

    List<Sobre> sobres =
        sobreRepository.findAllByUsuario_IdOrderByIdAsc(usuarioId);

    YearMonth mesActual = YearMonth.now();

    LocalDate desde = mesActual.atDay(1);
    LocalDate hasta = mesActual.plusMonths(1).atDay(1);

    List<SaldoSobreResponse> saldosSobres =
        sobres.stream()
            .map(
                sobre -> {
                  BigDecimal gastadoMes =
                      movimientoService.consultarGastosSobrePeriodo(
                          usuarioId, sobre.getId(), desde, hasta);

                  BigDecimal salidasPresupuesto =
                      movimientoPresupuestoService
                          .consultarSalidasPresupuestoSobrePeriodo(
                              usuarioId, sobre.getId(), desde, hasta);

                  BigDecimal saldo =
                      movimientoPresupuestoService.consultarSaldoSobre(
                          usuarioId, sobre.getId());

                  BigDecimal consumidoMes =
                      gastadoMes.subtract(salidasPresupuesto);

                  BigDecimal totalReferenciaBarra =
                      saldo.add(consumidoMes);

                  return new SaldoSobreResponse(
                      sobre.getId(),
                      sobre.getNombre(),
                      sobre.getDescripcion(),
                      sobre.getIcono(),
                      sobre.getColor(),
                      sobre.isActivo(),
                      sobre.getPresupuestoMensual(),
                      gastadoMes,
                      saldo,
                      consumidoMes,
                      totalReferenciaBarra);
                })
            .toList();

    BigDecimal totalSaldosSobres =
        saldosSobres.stream()
            .map(SaldoSobreResponse::saldo)
            .reduce(BigDecimal.ZERO, BigDecimal::add);

    BigDecimal saldoSinAsignar =
        saldoTotal.subtract(totalSaldosSobres);

    // Devolver únicamente los sobres activos al frontend.
    List<SaldoSobreResponse> saldosSobresActivos =
        saldosSobres.stream()
            .filter(SaldoSobreResponse::activo)
            .toList();

    return new ResumenPresupuestoResponse(
        saldoTotal,
        saldoSinAsignar,
        saldosSobresActivos);
  }
}

