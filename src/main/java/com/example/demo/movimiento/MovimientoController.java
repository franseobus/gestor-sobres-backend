package com.example.demo.movimiento;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.HttpStatus;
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
  public List<MovimientoResponse> listarMovimientos(@AuthenticationPrincipal Jwt jwt) {

    Long usuarioId = obtenerUsuarioId(jwt);

    return movimientoService.listarMovimientos(usuarioId);
  }

  @GetMapping("/sobre/{sobreId}")
  public List<MovimientoResponse> listarMovimientoPorSobre(
      @AuthenticationPrincipal Jwt jwt, @PathVariable Long sobreId) {

    Long usuarioId = obtenerUsuarioId(jwt);

    return movimientoService.listarMovimientoPorSobre(usuarioId, sobreId);
  }

  @GetMapping("/sin-sobre")
  public List<MovimientoResponse> listarMovimientoSinSobre(@AuthenticationPrincipal Jwt jwt) {

    Long usuarioId = obtenerUsuarioId(jwt);

    return movimientoService.listarMovimientoSinSobre(usuarioId);
  }

  @GetMapping("/{movimientoId}")
  public MovimientoResponse obtenerMovimiento(
      @AuthenticationPrincipal Jwt jwt, @PathVariable Long movimientoId) {

    Long usuarioId = obtenerUsuarioId(jwt);

    return movimientoService.obtenerMovimiento(usuarioId, movimientoId);
  }

  @GetMapping("/saldos/total")
  public BigDecimal consultarSaldoTotal(@AuthenticationPrincipal Jwt jwt) {

    return movimientoService.consultarSaldoTotal(obtenerUsuarioId(jwt));
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public MovimientoResponse crearMovimiento(
      @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody MovimientoRequest request) {

    Long usuarioId = obtenerUsuarioId(jwt);

    return movimientoService.crearMovimiento(usuarioId, request);
  }

  @PutMapping("/{movimientoId}")
  public MovimientoResponse actualizarMovimiento(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable Long movimientoId,
      @Valid @RequestBody MovimientoRequest request) {

    Long usuarioId = obtenerUsuarioId(jwt);

    return movimientoService.actualizarMovimiento(usuarioId, movimientoId, request);
  }

  private Long obtenerUsuarioId(Jwt jwt) {
    Number usuarioIdClaim = jwt.getClaim("usuarioId");
    return usuarioIdClaim.longValue();
  }
}
