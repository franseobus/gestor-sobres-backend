package com.example.demo;

import java.time.LocalDate;
import java.time.ZoneId;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.example.demo.recurrente.DiagnosticoFalloRecurrente;
import com.example.demo.usuario.UsuarioRepository;

@Component
@Profile("!test")
public class EjecucionRecurrentesOrquestador {

    private static final Logger logger =
            LoggerFactory.getLogger(EjecucionRecurrentesOrquestador.class);

    private static final ZoneId ZONA_HORARIA = ZoneId.of("Europe/Madrid");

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
        procesarUsuarios(LocalDate.now(ZONA_HORARIA));
    }

    @Scheduled(cron = "0 0 0 * * *", zone = "Europe/Madrid")
    public void procesarObligacionesDiarias() {
        procesarUsuarios(LocalDate.now(ZONA_HORARIA));
    }

    private void procesarUsuarios(LocalDate fecha) {
        logger.info("Procesando obligaciones recurrentes para la fecha {}", fecha);

        for (Long usuarioId : usuarioRepository.buscarIdsOrdenados()) {
            try {
                if (!cicloUsuario.procesar(usuarioId, fecha)) {
                    return;
                }
            } catch (RuntimeException ex) {
                DiagnosticoFalloRecurrente.registrar(logger, "ciclo_usuario", usuarioId, ex);
            }
        }
    }
}
