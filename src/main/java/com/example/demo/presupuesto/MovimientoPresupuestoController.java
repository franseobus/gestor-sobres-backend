package com.example.demo.presupuesto;

import com.example.demo.seguridad.UsuarioAutenticado;
import com.example.demo.presupuesto.dto.AsignarPresupuestoRequest;
import com.example.demo.presupuesto.dto.MovimientoPresupuestoResponse;
import com.example.demo.presupuesto.dto.RetirarPresupuestoRequest;
import com.example.demo.presupuesto.dto.TransferirPresupuestoRequest;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
      @UsuarioAutenticado Long usuarioId, @Valid @RequestBody AsignarPresupuestoRequest request) {

    return ResponseEntity.status(HttpStatus.CREATED)
        .body(presupuestoService.asignar(usuarioId, request));
  }

  @PostMapping("/retiradas")
  public ResponseEntity<List<MovimientoPresupuestoResponse>> retirar(
      @UsuarioAutenticado Long usuarioId, @Valid @RequestBody RetirarPresupuestoRequest request) {

    return ResponseEntity.status(HttpStatus.CREATED)
        .body(presupuestoService.retirar(usuarioId, request));
  }

  @PostMapping("/transferencias")
  public ResponseEntity<List<MovimientoPresupuestoResponse>> transferir(
      @UsuarioAutenticado Long usuarioId, @Valid @RequestBody TransferirPresupuestoRequest request) {

    return ResponseEntity.status(HttpStatus.CREATED)
        .body(presupuestoService.transferir(usuarioId, request));
  }

  @GetMapping("/movimientos")
  public List<MovimientoPresupuestoResponse> listar(@UsuarioAutenticado Long usuarioId) {

    return presupuestoService.listar(usuarioId);
  }

  @GetMapping("/saldos/sin-asignar")
  public BigDecimal consultarSaldoSinAsignar(@UsuarioAutenticado Long usuarioId) {

    return presupuestoService.consultarSaldoSinAsignar(usuarioId);
  }

  @GetMapping("/saldos/{sobreId}")
  public BigDecimal consultarSaldoSobre(
      @UsuarioAutenticado Long usuarioId, @PathVariable Long sobreId) {

    return presupuestoService.consultarSaldoSobre(usuarioId, sobreId);
  }
}
