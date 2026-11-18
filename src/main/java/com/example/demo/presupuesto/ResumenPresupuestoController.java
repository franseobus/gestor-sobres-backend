package com.example.demo.presupuesto;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.demo.presupuesto.dto.ResumenPresupuestoResponse;

@RestController
@RequestMapping("/api/presupuesto")
public class ResumenPresupuestoController {

  private final ResumenPresupuestoService resumenPresupuestoService;

  public ResumenPresupuestoController(ResumenPresupuestoService resumenPresupuestoService) {
    this.resumenPresupuestoService = resumenPresupuestoService;
  }

  @GetMapping("/resumen")
  public ResumenPresupuestoResponse consultarResumen(@AuthenticationPrincipal Jwt jwt) {

    Long usuarioId = jwt.getClaim("usuarioId");

    return resumenPresupuestoService.consultarResumen(usuarioId);
  }
}
