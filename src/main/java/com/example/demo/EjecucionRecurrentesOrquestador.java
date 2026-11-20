package com.example.demo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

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
        procesarUsuarios();
    }

    @Scheduled(cron = "0 0 0 * * *", zone = TiempoNegocio.ZONA)
    public void procesarObligacionesDiarias() {
        procesarUsuarios();
    }

    private void procesarUsuarios() {

        for (Long usuarioId : usuarioRepository.buscarIdsOrdenados()) {
            try {
                if (!cicloUsuario.procesar(usuarioId)) {
                    return;
                }
            } catch (RuntimeException ex) {
                DiagnosticoFalloRecurrente.registrar(logger, "ciclo_usuario", usuarioId, ex);
            }
        }
    }
}
