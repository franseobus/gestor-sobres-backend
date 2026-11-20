package com.example.demo.presupuesto;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.example.demo.presupuesto.dto.ResumenPresupuestoResponse;
import com.example.demo.sobre.dto.SaldoSobreResponse;
import com.example.demo.temporal.TiempoNegocio;

@Service
public class ResumenPresupuestoService {

  private final MovimientoPresupuestoRepository movimientosPresupuesto;
  private final TiempoNegocio tiempo;

  public ResumenPresupuestoService(MovimientoPresupuestoRepository movimientosPresupuesto, TiempoNegocio tiempo) {
    this.movimientosPresupuesto = movimientosPresupuesto;
    this.tiempo = tiempo;
  }

  @Transactional(readOnly = true)
  public ResumenPresupuestoResponse consultarResumen(Long usuarioId) {
    var desde = YearMonth.from(tiempo.hoy()).atDay(1);
    var filas = movimientosPresupuesto.buscarResumen(usuarioId, desde, desde.plusMonths(1));
    if (filas.isEmpty()) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Usuario no encontrado");
    }

    var saldos = new ArrayList<SaldoSobreResponse>();
    BigDecimal saldoTotal = filas.getFirst().getSaldoTotal();
    BigDecimal sinAsignar = saldoTotal;
    for (var fila : filas) {
      if (fila.getSobreId() == null) {
        continue;
      }
      BigDecimal consumido = fila.getGastado().subtract(fila.getSalidas());
      BigDecimal saldo = fila.getSaldo();
      sinAsignar = sinAsignar.subtract(saldo);
      saldos.add(new SaldoSobreResponse(fila.getSobreId(), fila.getNombre(), fila.getDescripcion(),
          fila.getIcono(), fila.getColor(), fila.getPresupuestoMensual(), fila.getGastado(), saldo,
          consumido, saldo.add(consumido)));
    }
    return new ResumenPresupuestoResponse(saldoTotal, sinAsignar, List.copyOf(saldos));
  }
}
