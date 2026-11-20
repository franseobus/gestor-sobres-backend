package com.example.demo.movimiento;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.HttpStatus;
import com.example.demo.seguridad.UsuarioAutenticado;
import com.example.demo.movimiento.dto.MovimientoRequest;
import com.example.demo.movimiento.dto.MovimientoResponse;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/movimientos")
public class MovimientoController {

  private final MovimientoService movimientoService;

  public MovimientoController(MovimientoService movimientoService) {
    this.movimientoService = movimientoService;
  }

  @GetMapping
  public List<MovimientoResponse> listarMovimientos(@UsuarioAutenticado Long usuarioId) {

    return movimientoService.listarMovimientos(usuarioId);
  }

  @GetMapping("/sobre/{sobreId}")
  public List<MovimientoResponse> listarMovimientoPorSobre(
      @UsuarioAutenticado Long usuarioId, @PathVariable Long sobreId) {

    return movimientoService.listarMovimientoPorSobre(usuarioId, sobreId);
  }

  @GetMapping("/sin-sobre")
  public List<MovimientoResponse> listarMovimientoSinSobre(@UsuarioAutenticado Long usuarioId) {

    return movimientoService.listarMovimientoSinSobre(usuarioId);
  }

  @GetMapping("/{movimientoId}")
  public MovimientoResponse obtenerMovimiento(
      @UsuarioAutenticado Long usuarioId, @PathVariable Long movimientoId) {

    return movimientoService.obtenerMovimiento(usuarioId, movimientoId);
  }

  @GetMapping("/saldos/total")
  public BigDecimal consultarSaldoTotal(@UsuarioAutenticado Long usuarioId) {

    return movimientoService.consultarSaldoTotal(usuarioId);
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public MovimientoResponse crearMovimiento(
      @UsuarioAutenticado Long usuarioId, @Valid @RequestBody MovimientoRequest request) {

    return movimientoService.crearMovimiento(usuarioId, request);
  }

  @PutMapping("/{movimientoId}")
  public MovimientoResponse actualizarMovimiento(
      @UsuarioAutenticado Long usuarioId,
      @PathVariable Long movimientoId,
      @Valid @RequestBody MovimientoRequest request) {

    return movimientoService.actualizarMovimiento(usuarioId, movimientoId, request);
  }
}
