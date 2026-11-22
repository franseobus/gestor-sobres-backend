
package com.example.demo.usuario;

import java.time.LocalDateTime;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.example.demo.ingreso.IngresoRepository;
import com.example.demo.sobre.SobreRepository;
import com.example.demo.usuario.dto.RegistroUsuarioRequest;
import com.example.demo.usuario.dto.UsuarioResponse;

@Service
public class UsuarioService {

    private final UsuarioRepository usuarioRepository;
    private final PasswordEncoder passwordEncoder;
    private final IngresoRepository ingresoRepository;
    private final SobreRepository sobreRepository;

    public UsuarioService(
            UsuarioRepository usuarioRepository,
            PasswordEncoder passwordEncoder,
            IngresoRepository ingresoRepository,
            SobreRepository sobreRepository) {

        this.usuarioRepository = usuarioRepository;
        this.passwordEncoder = passwordEncoder;
        this.ingresoRepository = ingresoRepository;
        this.sobreRepository = sobreRepository;
    }

    @Transactional
    public UsuarioResponse registrarUsuario(RegistroUsuarioRequest request) {

        if (usuarioRepository.existsByEmail(request.email())) {
            throw new IllegalArgumentException(
                    "Ya existe un usuario con ese email");
        }

        Usuario usuario = new Usuario();

        usuario.setNombre(request.nombre());
        usuario.setEmail(request.email());
        usuario.setContrasena(
                passwordEncoder.encode(request.contrasena()));
        usuario.setFechaCreacion(LocalDateTime.now());
        usuario.setConfiguracionInicialCompletada(false);

        Usuario usuarioGuardado = usuarioRepository.save(usuario);

        return convertirAResponse(usuarioGuardado);
    }

    public Usuario autenticar(String email, String contrasena) {

        Usuario usuario = usuarioRepository.findByEmail(email)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Credenciales incorrectas"));

        if (!passwordEncoder.matches(
                contrasena, usuario.getContrasena())) {

            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Credenciales incorrectas");
        }

        return usuario;
    }

    @Transactional(readOnly = true)
    public UsuarioResponse obtenerPerfil(Long usuarioId) {

        Usuario usuario = usuarioRepository.findById(usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Usuario no encontrado"));

        return convertirAResponse(usuario);
    }

    @Transactional
    public UsuarioResponse completarConfiguracionInicial(Long usuarioId) {

        Usuario usuario = usuarioRepository.findById(usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Usuario no encontrado"));

        if (usuario.isConfiguracionInicialCompletada()) {
            return convertirAResponse(usuario);
        }

        if (!ingresoRepository.existsByUsuario_IdAndActivoTrue(usuarioId)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Debes crear al menos un ingreso recurrente activo");
        }

        if (!sobreRepository.existsByUsuario_IdAndActivoTrue(usuarioId)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Debes crear al menos un sobre activo");
        }

        usuario.setConfiguracionInicialCompletada(true);

        return convertirAResponse(usuario);
    }

    private UsuarioResponse convertirAResponse(Usuario usuario) {

        return new UsuarioResponse(
                usuario.getId(),
                usuario.getNombre(),
                usuario.getEmail(),
                usuario.getFechaCreacion(),
                usuario.isConfiguracionInicialCompletada()
        );
    }
}
