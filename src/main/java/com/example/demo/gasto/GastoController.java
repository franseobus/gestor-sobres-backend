
package com.example.demo.gasto;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.demo.gasto.dto.GastoRequest;
import com.example.demo.gasto.dto.GastoResponse;
import com.example.demo.gasto.dto.GastoRecurrenteEjecucionIntentoResponse;

import jakarta.validation.Valid;

@RestController
@RequestMapping("api/gastos-recurrentes")
public class GastoController {

    private final GastoService gastoService;

    public GastoController(GastoService gastoService) {
        this.gastoService = gastoService;
    }

    @GetMapping
    public ResponseEntity<List<GastoResponse>> listarGastos(
            @AuthenticationPrincipal Jwt jwt) {

        Long usuarioId = obtenerUsuarioId(jwt);

        List<GastoResponse> respuesta =
                gastoService.listarGastos(usuarioId);

        return ResponseEntity.ok(respuesta);
    }

    @GetMapping("/sobre/{sobreId}")
    public ResponseEntity<List<GastoResponse>> listarGastosPorSobre(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable Long sobreId) {

        Long usuarioId = obtenerUsuarioId(jwt);

        List<GastoResponse> respuesta =
                gastoService.listarGastosPorSobre(usuarioId, sobreId);

        return ResponseEntity.ok(respuesta);
    }

    @PostMapping
    public ResponseEntity<GastoResponse> crearGasto(
            @Valid @RequestBody GastoRequest request,
            @AuthenticationPrincipal Jwt jwt) {

        Long usuarioId = obtenerUsuarioId(jwt);

        GastoResponse respuesta =
                gastoService.crearGasto(usuarioId, request);

        return ResponseEntity.status(HttpStatus.CREATED).body(respuesta);
    }

    @PutMapping("/{id}")
    public ResponseEntity<GastoResponse> actualizarGasto(
            @PathVariable Long id,
            @Valid @RequestBody GastoRequest request,
            @AuthenticationPrincipal Jwt jwt) {

        Long usuarioId = obtenerUsuarioId(jwt);

        GastoResponse respuesta =
                gastoService.actualizarGasto(usuarioId, id, request);

        return ResponseEntity.ok(respuesta);
    }

    @GetMapping("/{id}")
    public ResponseEntity<GastoResponse> obtenerGasto(
            @PathVariable Long id,
            @AuthenticationPrincipal Jwt jwt) {

        Long usuarioId = obtenerUsuarioId(jwt);

        GastoResponse respuesta =
                gastoService.obtenerGasto(usuarioId, id);

        return ResponseEntity.ok(respuesta);
    }

    @GetMapping("/{id}/historial")
    public ResponseEntity<List<GastoRecurrenteEjecucionIntentoResponse>>
            consultarHistorial(
                    @PathVariable Long id,
                    @AuthenticationPrincipal Jwt jwt) {

        Long usuarioId = obtenerUsuarioId(jwt);

        List<GastoRecurrenteEjecucionIntentoResponse> respuesta =
                gastoService.consultarHistorial(usuarioId, id);

        return ResponseEntity.ok(respuesta);
    }

    @PatchMapping("/{id}/desactivar")
    public ResponseEntity<GastoResponse> desactivarGasto(
            @PathVariable Long id,
            @AuthenticationPrincipal Jwt jwt) {

        Long usuarioId = obtenerUsuarioId(jwt);

        GastoResponse respuesta =
                gastoService.desactivarGasto(usuarioId, id);

        return ResponseEntity.ok(respuesta);
    }

    private Long obtenerUsuarioId(Jwt jwt) {
        Number usuarioIdClaim = jwt.getClaim("usuarioId");
        return usuarioIdClaim.longValue();
    }
}
