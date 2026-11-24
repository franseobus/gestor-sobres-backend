
package com.example.demo.sobre;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.demo.sobre.dto.ActualizarSobreRequest;
import com.example.demo.sobre.dto.CrearSobreRequest;
import com.example.demo.sobre.dto.SobreResponse;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/sobres")
public class SobreController {

  private final SobreService sobreService;

  public SobreController(SobreService sobreService) {
    this.sobreService = sobreService;
  }

  @GetMapping
  public ResponseEntity<List<SobreResponse>> listarSobres(
      @AuthenticationPrincipal Jwt jwt) {

    Long usuarioId = obtenerUsuarioId(jwt);

    List<SobreResponse> respuesta =
        sobreService.listarSobres(usuarioId);

    return ResponseEntity.ok(respuesta);
  }

  @GetMapping("/{id}")
  public ResponseEntity<SobreResponse> obtenerSobre(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable Long id) {

    Long usuarioId = obtenerUsuarioId(jwt);

    SobreResponse respuesta =
        sobreService.obtenerSobre(usuarioId, id);

    return ResponseEntity.ok(respuesta);
  }

  @PostMapping
  public ResponseEntity<SobreResponse> crearSobre(
      @AuthenticationPrincipal Jwt jwt,
      @Valid @RequestBody CrearSobreRequest request) {

    Long usuarioId = obtenerUsuarioId(jwt);

    SobreResponse respuesta =
        sobreService.crearSobre(usuarioId, request);

    return ResponseEntity.status(HttpStatus.CREATED).body(respuesta);
  }

  @PutMapping("/{id}")
  public ResponseEntity<SobreResponse> actualizarSobre(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable Long id,
      @Valid @RequestBody ActualizarSobreRequest request) {

    Long usuarioId = obtenerUsuarioId(jwt);

    SobreResponse respuesta =
        sobreService.actualizarSobre(usuarioId, id, request);

    return ResponseEntity.ok(respuesta);
  }

  @DeleteMapping("/{id}")
  public ResponseEntity<SobreResponse> desactivarSobre(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable Long id) {

    Long usuarioId = obtenerUsuarioId(jwt);

    SobreResponse respuesta =
        sobreService.desactivarSobre(usuarioId, id);

    return ResponseEntity.ok(respuesta);
  }

  private Long obtenerUsuarioId(Jwt jwt) {
    Number usuarioIdClaim = jwt.getClaim("usuarioId");
    return usuarioIdClaim.longValue();
  }
}

