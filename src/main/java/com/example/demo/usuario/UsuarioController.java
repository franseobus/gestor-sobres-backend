
package com.example.demo.usuario;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;

import com.example.demo.usuario.dto.RegistroUsuarioRequest;
import com.example.demo.usuario.dto.UsuarioResponse;
import com.example.demo.seguridad.JwtService;
import com.example.demo.usuario.dto.LoginRequest;
import com.example.demo.usuario.dto.LoginResponse;

@RestController
@RequestMapping("/api/usuarios")
public class UsuarioController {

    private final UsuarioService usuarioService;
    private final JwtService jwtService;

    public UsuarioController(
            UsuarioService usuarioService,
            JwtService jwtService) {

        this.usuarioService = usuarioService;
        this.jwtService = jwtService;
    }

    @PostMapping("/registro")
    public ResponseEntity<UsuarioResponse> registrarUsuario(
            @Valid @RequestBody RegistroUsuarioRequest request) {

        UsuarioResponse respuesta = usuarioService.registrarUsuario(request);

        return ResponseEntity.status(HttpStatus.CREATED).body(respuesta);
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> iniciarSesion(
            @Valid @RequestBody LoginRequest request) {

        Usuario usuario = usuarioService.autenticar(
                request.email(),
                request.contrasena());

        String token = jwtService.generarToken(
                usuario.getId(),
                usuario.getEmail());

        LoginResponse respuesta = new LoginResponse(token, "Bearer");

        return ResponseEntity.ok(respuesta);
    }

    @GetMapping("/me")
    public ResponseEntity<UsuarioResponse> obtenerMiPerfil(
            @AuthenticationPrincipal Jwt jwt) {

        Number usuarioIdClaim = jwt.getClaim("usuarioId");
        Long usuarioId = usuarioIdClaim.longValue();

        UsuarioResponse respuesta = usuarioService.obtenerPerfil(usuarioId);

        return ResponseEntity.ok(respuesta);
    }

    @PatchMapping("/me/configuracion-inicial")
    public ResponseEntity<UsuarioResponse> completarConfiguracionInicial(
            @AuthenticationPrincipal Jwt jwt) {

        Number usuarioIdClaim = jwt.getClaim("usuarioId");
        Long usuarioId = usuarioIdClaim.longValue();

        UsuarioResponse respuesta =
                usuarioService.completarConfiguracionInicial(usuarioId);

        return ResponseEntity.ok(respuesta);
    }
}
