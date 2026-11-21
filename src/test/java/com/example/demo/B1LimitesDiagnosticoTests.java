package com.example.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.util.List;

import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.scheduling.support.TaskUtils;

import com.example.demo.EjecucionRecurrentesOrquestador.FalloBusquedaUsuariosAlArrancar;
import com.example.demo.exception.DiagnosticoFalloArranque;
import com.example.demo.usuario.UsuarioRepository;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

class B1LimitesDiagnosticoTests {
  private static final String MARCADOR = "B1_CAUSA_INTERNA";

  @Test
  void elReporteDeFlywayConservaFaseClaseYSqlstateSinAdjuntarLaExcepcion() {
    var migracion = new FlywayException(MARCADOR, new SQLException(MARCADOR, "23514"));
    comprobarDiagnostico(new IllegalStateException(migracion), "migracion_flyway",
        FlywayException.class, "23514");
  }

  @Test
  void unFalloAjenoConservaElTratamientoDeArranqueDeSpringBoot() {
    try (var contexto = new GenericApplicationContext()) {
      var reportero = new DiagnosticoFalloArranque(contexto);
      assertThat(reportero.reportException(new IllegalStateException(MARCADOR))).isFalse();
    }
  }

  @Test
  void unFalloEnLaBusquedaDeArranqueSePropagaConSuCausaYSeReportaDeFormaSegura() {
    var usuarios = mock(UsuarioRepository.class);
    var ciclo = mock(CicloRecurrenteUsuario.class);
    var causa = new IllegalStateException(new SQLException(MARCADOR, MARCADOR));
    when(usuarios.buscarIdsOrdenados()).thenThrow(causa);

    var tarea = new EjecucionRecurrentesOrquestador(ciclo, usuarios);
    Throwable fallo = catchThrowable(tarea::recuperarObligacionesAlArrancar);

    assertThat(fallo).isInstanceOf(FalloBusquedaUsuariosAlArrancar.class).hasCause(causa);
    verifyNoInteractions(ciclo);
    comprobarDiagnostico(fallo, "buscar_usuarios_arranque", IllegalStateException.class, "-");
  }

  @Test
  void elFalloDeBusquedaDiariaDejaElSiguienteCicloDisponible() {
    var usuarios = mock(UsuarioRepository.class);
    var ciclo = mock(CicloRecurrenteUsuario.class);
    var causa = new IllegalStateException(new SQLException(MARCADOR, "08006"));
    when(usuarios.buscarIdsOrdenados()).thenThrow(causa, causa).thenReturn(List.of(1L));

    var tarea = new EjecucionRecurrentesOrquestador(ciclo, usuarios);
    Throwable fallo = catchThrowable(tarea::procesarObligacionesDiarias);
    assertThat(fallo).isInstanceOf(RuntimeException.class).hasNoCause();
    assertThat(fallo.getStackTrace()).isEmpty();
    assertThat(fallo.getMessage()).contains(
        "fase=buscar_usuarios_ciclo", "excepcion=java.lang.IllegalStateException", "sqlstate=08006")
        .doesNotContain(MARCADOR);

    var llamadaProgramada =
        TaskUtils.decorateTaskWithErrorHandler(tarea::procesarObligacionesDiarias, null, true);
    llamadaProgramada.run();
    verifyNoInteractions(ciclo);

    llamadaProgramada.run();
    verify(ciclo).procesar(1L);
  }

  private void comprobarDiagnostico(Throwable fallo, String fase, Class<?> tipo, String sqlstate) {
    var logger = (Logger) LoggerFactory.getLogger(DiagnosticoFalloArranque.class);
    var eventos = new ListAppender<ILoggingEvent>();
    eventos.start();
    logger.addAppender(eventos);
    try (var contexto = new GenericApplicationContext()) {
      assertThat(new DiagnosticoFalloArranque(contexto).reportException(fallo)).isTrue();
      assertThat(eventos.list).singleElement().satisfies(evento -> {
        assertThat(evento.getLevel()).isEqualTo(Level.ERROR);
        assertThat(evento.getThrowableProxy()).isNull();
        assertThat(evento.getFormattedMessage()).contains(
            "fase=" + fase, "excepcion=" + tipo.getName(), "sqlstate=" + sqlstate)
            .doesNotContain(MARCADOR);
      });
    } finally {
      logger.detachAppender(eventos);
      eventos.stop();
    }
  }
}
