
package com.example.demo.ingreso;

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
import com.example.demo.ingreso.dto.ActualizarIngresoRequest;
import com.example.demo.ingreso.dto.DesactivarIngresoRequest;
import com.example.demo.ingreso.dto.IngresoRequest;
import com.example.demo.ingreso.dto.IngresoResponse;

import jakarta.validation.Valid;

@RestController
@RequestMapping("api/ingresos-recurrentes")
public class IngresoController {

    private final IngresoService ingresoService;

    public IngresoController(IngresoService ingresoService) {
        this.ingresoService = ingresoService;
    }

    @GetMapping
    public ResponseEntity<List<IngresoResponse>> listarIngresos(
            @UsuarioAutenticado Long usuarioId) {

        List<IngresoResponse> respuesta =
                ingresoService.listarIngresos(usuarioId);

        return ResponseEntity.ok(respuesta);
    }

    @PostMapping
    public ResponseEntity<IngresoResponse> crearIngreso(
            @Valid @RequestBody IngresoRequest request,
            @UsuarioAutenticado Long usuarioId) {

        IngresoResponse respuesta =
                ingresoService.crearIngreso(usuarioId, request);

        return ResponseEntity.status(HttpStatus.CREATED).body(respuesta);
    }

    @GetMapping("/{id}")
    public ResponseEntity<IngresoResponse> obtenerIngreso(
            @PathVariable Long id,
            @UsuarioAutenticado Long usuarioId) {

        IngresoResponse respuesta =
                ingresoService.obtenerIngreso(usuarioId, id);

        return ResponseEntity.ok(respuesta);
    }

    @PutMapping("/{id}")
    public ResponseEntity<IngresoResponse> actualizarIngreso(
            @PathVariable Long id,
            @Valid @RequestBody ActualizarIngresoRequest request,
            @UsuarioAutenticado Long usuarioId) {

        IngresoResponse respuesta =
                ingresoService.actualizarIngreso(usuarioId, id, request);

        return ResponseEntity.ok(respuesta);
    }

    @PatchMapping("/{id}/desactivar")
    public ResponseEntity<IngresoResponse> desactivarIngreso(
            @PathVariable Long id,
            @Valid @RequestBody DesactivarIngresoRequest request,
            @UsuarioAutenticado Long usuarioId) {

        IngresoResponse respuesta =
                ingresoService.desactivarIngreso(usuarioId, id, request);

        return ResponseEntity.ok(respuesta);
    }
}

