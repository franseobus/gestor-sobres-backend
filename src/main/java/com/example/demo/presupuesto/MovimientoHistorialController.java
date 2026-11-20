package com.example.demo.presupuesto;

import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.demo.seguridad.UsuarioAutenticado;
import com.example.demo.presupuesto.dto.MovimientoHistorialResponse;

@RestController
@RequestMapping("/api/presupuesto/sobres")
public class MovimientoHistorialController {

  private final MovimientoPresupuestoService movimientoPresupuestoService;

  public MovimientoHistorialController(MovimientoPresupuestoService movimientoPresupuestoService) {
    this.movimientoPresupuestoService = movimientoPresupuestoService;
  }

  @GetMapping("/{sobreId}/movimientos")
  public Page<MovimientoHistorialResponse> consultarHistorial(
      @UsuarioAutenticado Long usuarioId,
      @PathVariable Long sobreId,
      @RequestParam(defaultValue = "0") int page) {

    return movimientoPresupuestoService.consultarHistorialSobre(usuarioId, sobreId, page);
  }
}
