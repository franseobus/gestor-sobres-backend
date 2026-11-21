
package com.example.demo.usuario;


import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import com.example.demo.exception.ConflictoDeNegocioException;
import com.example.demo.temporal.TiempoNegocio;
import com.example.demo.usuario.dto.RegistroUsuarioRequest;
import com.example.demo.usuario.dto.UsuarioResponse;

@Service
public class UsuarioService {

    private final UsuarioRepository usuarioRepository;
    private final PasswordEncoder passwordEncoder;
    private final TiempoNegocio tiempo;

    public UsuarioService(
            UsuarioRepository usuarioRepository,
            PasswordEncoder passwordEncoder,
            TiempoNegocio tiempo) {
        this.tiempo = tiempo;

        this.usuarioRepository = usuarioRepository;

        this.passwordEncoder = passwordEncoder;
    }

    public UsuarioResponse registrarUsuario(RegistroUsuarioRequest request) {

        if (usuarioRepository.existsByEmail(request.email())) {
            throw ConflictoDeNegocioException.emailDuplicado();
        }

        Usuario usuario = new Usuario();

        usuario.setNombre(request.nombre());
        usuario.setEmail(request.email());
        usuario.setContrasena(passwordEncoder.encode(request.contrasena()));
        usuario.setFechaCreacion(tiempo.instante());


        Usuario usuarioGuardado;
        try {
            // save abre la transacción de inserción y Spring la revierte antes de propagar el fallo.
            usuarioGuardado = usuarioRepository.save(usuario);
        } catch (DataIntegrityViolationException ex) {
            if (!TransactionSynchronizationManager.isActualTransactionActive()
                    && esColisionDeEmail(ex)) {
                throw ConflictoDeNegocioException.emailDuplicado();
            }
            throw ex;
        }

        return new UsuarioResponse(
                usuarioGuardado.getId(),
                usuarioGuardado.getNombre(),
                usuarioGuardado.getEmail(),
                TiempoNegocio.horaMadrid(usuarioGuardado.getFechaCreacion()));

    }

    private boolean esColisionDeEmail(DataIntegrityViolationException fallo) {
        // El estado y el nombre deben proceder de la misma violación reconocida por Hibernate.
        for (Throwable causa = fallo; causa != null; causa = causa.getCause()) {
            if (causa instanceof ConstraintViolationException violacion) {
                return "23505".equals(violacion.getSQLState())
                        && "usuarios_email_key".equals(violacion.getConstraintName());
            }
        }
        return false;
    }

    public Usuario autenticar(String email, String contrasena) {

        Usuario usuario = usuarioRepository.findByEmail(email)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "Credenciales incorrectas"));

        if (!passwordEncoder.matches(contrasena, usuario.getContrasena())) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "Credenciales incorrectas");
        }

        return usuario;
    }

    public UsuarioResponse obtenerPerfil(Long usuarioId) {

        Usuario usuario = usuarioRepository.findById(usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Usuario no encontrado"));

        return new UsuarioResponse(
                usuario.getId(),
                usuario.getNombre(),
                usuario.getEmail(),
                TiempoNegocio.horaMadrid(usuario.getFechaCreacion()));
    }


}