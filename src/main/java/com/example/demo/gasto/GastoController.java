
package com.example.demo.gasto;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.demo.seguridad.UsuarioAutenticado;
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
            @UsuarioAutenticado Long usuarioId) {

        List<GastoResponse> respuesta =
                gastoService.listarGastos(usuarioId);

        return ResponseEntity.ok(respuesta);
    }

    @GetMapping("/sobre/{sobreId}")
    public ResponseEntity<List<GastoResponse>> listarGastosPorSobre(
            @UsuarioAutenticado Long usuarioId,
            @PathVariable Long sobreId) {

        List<GastoResponse> respuesta =
                gastoService.listarGastosPorSobre(usuarioId, sobreId);

        return ResponseEntity.ok(respuesta);
    }

    @PostMapping
    public ResponseEntity<GastoResponse> crearGasto(
            @Valid @RequestBody GastoRequest request,
            @UsuarioAutenticado Long usuarioId) {

        GastoResponse respuesta =
                gastoService.crearGasto(usuarioId, request);

        return ResponseEntity.status(HttpStatus.CREATED).body(respuesta);
    }

    @PutMapping("/{id}")
    public ResponseEntity<GastoResponse> actualizarGasto(
            @PathVariable Long id,
            @Valid @RequestBody GastoRequest request,
            @UsuarioAutenticado Long usuarioId) {

        GastoResponse respuesta =
                gastoService.actualizarGasto(usuarioId, id, request);

        return ResponseEntity.ok(respuesta);
    }

    @GetMapping("/{id}")
    public ResponseEntity<GastoResponse> obtenerGasto(
            @PathVariable Long id,
            @UsuarioAutenticado Long usuarioId) {

        GastoResponse respuesta =
                gastoService.obtenerGasto(usuarioId, id);

        return ResponseEntity.ok(respuesta);
    }

    @GetMapping("/{id}/historial")
    public ResponseEntity<List<GastoRecurrenteEjecucionIntentoResponse>>
            consultarHistorial(
                    @PathVariable Long id,
                    @UsuarioAutenticado Long usuarioId) {

        List<GastoRecurrenteEjecucionIntentoResponse> respuesta =
                gastoService.consultarHistorial(usuarioId, id);

        return ResponseEntity.ok(respuesta);
    }

    @PatchMapping("/{id}/desactivar")
    public ResponseEntity<GastoResponse> desactivarGasto(
            @PathVariable Long id,
            @UsuarioAutenticado Long usuarioId) {

        GastoResponse respuesta =
                gastoService.desactivarGasto(usuarioId, id);

        return ResponseEntity.ok(respuesta);
    }
}
