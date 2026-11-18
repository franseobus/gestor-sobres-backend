package com.example.demo.presupuesto;

import com.example.demo.presupuesto.dto.AsignarPresupuestoRequest;
import com.example.demo.presupuesto.dto.MovimientoPresupuestoResponse;
import com.example.demo.presupuesto.dto.RetirarPresupuestoRequest;
import com.example.demo.presupuesto.dto.TransferirPresupuestoRequest;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;

@RestController
@RequestMapping("/api/presupuestos")
public class MovimientoPresupuestoController {

  private final MovimientoPresupuestoService presupuestoService;

  public MovimientoPresupuestoController(MovimientoPresupuestoService presupuestoService) {
    this.presupuestoService = presupuestoService;
  }

  @PostMapping("/asignaciones")
  public ResponseEntity<MovimientoPresupuestoResponse> asignar(
      @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody AsignarPresupuestoRequest request) {

    Long usuarioId = obtenerUsuarioId(jwt);

    return ResponseEntity.status(HttpStatus.CREATED)
        .body(presupuestoService.asignar(usuarioId, request));
  }

  @PostMapping("/retiradas")
  public ResponseEntity<List<MovimientoPresupuestoResponse>> retirar(
      @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody RetirarPresupuestoRequest request) {

    Long usuarioId = obtenerUsuarioId(jwt);

    return ResponseEntity.status(HttpStatus.CREATED)
        .body(presupuestoService.retirar(usuarioId, request));
  }

  @PostMapping("/transferencias")
  public ResponseEntity<List<MovimientoPresupuestoResponse>> transferir(
      @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody TransferirPresupuestoRequest request) {

    Long usuarioId = obtenerUsuarioId(jwt);

    return ResponseEntity.status(HttpStatus.CREATED)
        .body(presupuestoService.transferir(usuarioId, request));
  }

  @GetMapping("/movimientos")
  public List<MovimientoPresupuestoResponse> listar(@AuthenticationPrincipal Jwt jwt) {

    return presupuestoService.listar(obtenerUsuarioId(jwt));
  }

  @GetMapping("/saldos/sin-asignar")
  public BigDecimal consultarSaldoSinAsignar(@AuthenticationPrincipal Jwt jwt) {

    return presupuestoService.consultarSaldoSinAsignar(obtenerUsuarioId(jwt));
  }

  @GetMapping("/saldos/{sobreId}")
  public BigDecimal consultarSaldoSobre(
      @AuthenticationPrincipal Jwt jwt, @PathVariable Long sobreId) {

    return presupuestoService.consultarSaldoSobre(obtenerUsuarioId(jwt), sobreId);
  }

  private Long obtenerUsuarioId(Jwt jwt) {
    return jwt.getClaim("usuarioId");
  }
}
