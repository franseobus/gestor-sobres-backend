package com.example.demo;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.example.demo.exception.DiagnosticoJdbc;
import com.example.demo.recurrente.DiagnosticoFalloRecurrente;
import com.example.demo.temporal.TiempoNegocio;
import com.example.demo.usuario.UsuarioRepository;

@Component
@Profile("!test")
public class EjecucionRecurrentesOrquestador {

    private static final Logger logger =
            LoggerFactory.getLogger(EjecucionRecurrentesOrquestador.class);

    private final CicloRecurrenteUsuario cicloUsuario;
    private final UsuarioRepository usuarioRepository;

    public EjecucionRecurrentesOrquestador(
            CicloRecurrenteUsuario cicloUsuario,
            UsuarioRepository usuarioRepository) {
        this.cicloUsuario = cicloUsuario;
        this.usuarioRepository = usuarioRepository;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recuperarObligacionesAlArrancar() {
        List<Long> usuarios;
        try {
            usuarios = usuarioRepository.buscarIdsOrdenados();
        } catch (RuntimeException ex) {
            throw new FalloBusquedaUsuariosAlArrancar(ex);
        }
        procesarUsuarios(usuarios);
    }

    @Scheduled(cron = "0 0 0 * * *", zone = TiempoNegocio.ZONA)
    public void procesarObligacionesDiarias() {
        List<Long> usuarios;
        try {
            usuarios = usuarioRepository.buscarIdsOrdenados();
        } catch (RuntimeException ex) {
            throw new FalloBusquedaUsuariosProgramada(ex);
        }
        procesarUsuarios(usuarios);
    }

    private void procesarUsuarios(List<Long> usuarios) {
        for (Long usuarioId : usuarios) {
            try {
                if (!cicloUsuario.procesar(usuarioId)) {
                    return;
                }
            } catch (RuntimeException ex) {
                DiagnosticoFalloRecurrente.registrar(logger, "ciclo_usuario", usuarioId, ex);
            }
        }
    }

    public static final class FalloBusquedaUsuariosAlArrancar extends IllegalStateException {
        private FalloBusquedaUsuariosAlArrancar(RuntimeException causa) {
            super("Falló la búsqueda inicial de usuarios.", causa);
        }
    }

    private static final class FalloBusquedaUsuariosProgramada extends RuntimeException {
        private FalloBusquedaUsuariosProgramada(RuntimeException fallo) {
            // Spring observa el fallo y mantiene el siguiente ciclo programado.
            super("Fallo de recurrencia: fase=buscar_usuarios_ciclo, excepcion="
                    + fallo.getClass().getName() + ", sqlstate=" + DiagnosticoJdbc.obtenerSqlState(fallo),
                    null, false, false);
        }
    }
}
