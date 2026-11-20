package com.example.demo.presupuesto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.demo.movimiento.MovimientoService;
import com.example.demo.presupuesto.dto.ResumenPresupuestoResponse;
import com.example.demo.sobre.Sobre;
import com.example.demo.sobre.SobreRepository;
import com.example.demo.sobre.dto.SaldoSobreResponse;
import com.example.demo.temporal.TiempoNegocio;

@Service
public class ResumenPresupuestoService {

  private final MovimientoService movimientoService;
  private final MovimientoPresupuestoService movimientoPresupuestoService;
  private final SobreRepository sobreRepository;
  private final TiempoNegocio tiempo;

  public ResumenPresupuestoService(
      MovimientoService movimientoService,
      MovimientoPresupuestoService movimientoPresupuestoService,
      SobreRepository sobreRepository,
      TiempoNegocio tiempo) {
      this.tiempo = tiempo;

    this.movimientoService = movimientoService;
    this.movimientoPresupuestoService = movimientoPresupuestoService;
    this.sobreRepository = sobreRepository;
  }

  @Transactional(readOnly = true)
  public ResumenPresupuestoResponse consultarResumen(Long usuarioId) {

    BigDecimal saldoTotal = movimientoService.consultarSaldoTotal(usuarioId);

    List<Sobre> sobres = sobreRepository.findAllByUsuario_IdOrderByIdAsc(usuarioId);

    YearMonth mesActual = YearMonth.from(tiempo.hoy());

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
                      movimientoPresupuestoService.consultarSalidasPresupuestoSobrePeriodo(
                          usuarioId, sobre.getId(), desde, hasta);

                  BigDecimal saldo =
                      movimientoPresupuestoService.consultarSaldoSobre(usuarioId, sobre.getId());

                  BigDecimal consumidoMes = gastadoMes.subtract(salidasPresupuesto);

                  BigDecimal totalReferenciaBarra = saldo.add(consumidoMes);

                  return new SaldoSobreResponse(
                      sobre.getId(),
                      sobre.getNombre(),
                      sobre.getDescripcion(),
                      sobre.getIcono(),
                      sobre.getColor(),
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

    BigDecimal saldoSinAsignar = saldoTotal.subtract(totalSaldosSobres);

    return new ResumenPresupuestoResponse(saldoTotal, saldoSinAsignar, saldosSobres);
  }
}
