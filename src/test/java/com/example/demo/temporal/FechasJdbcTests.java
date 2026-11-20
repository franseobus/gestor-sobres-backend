package com.example.demo.temporal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

import com.example.demo.movimiento.MovimientoService;
import com.example.demo.movimiento.TipoMovimiento;
import com.example.demo.movimiento.dto.MovimientoRequest;
import com.example.demo.presupuesto.MovimientoPresupuestoRepository;
import com.example.demo.presupuesto.MovimientoPresupuestoService;
import com.example.demo.presupuesto.ResumenPresupuestoService;
import com.example.demo.seguridad.JwtService;
import com.example.demo.support.IsolatedPostgres;
import com.example.demo.support.RelojPruebas;

import org.springframework.data.domain.PageRequest;

@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@IsolatedPostgres
@Import(RelojPruebas.Configuracion.class)
class FechasJdbcTests {

  private static final LocalDate FECHA = LocalDate.of(2011, 12, 30);
  private static final LocalDate OTRA = FECHA.minusDays(1);

  @Autowired private JdbcClient jdbc;
  @Autowired private MovimientoService movimientos;
  @Autowired private MovimientoPresupuestoRepository historial;
  @Autowired private MovimientoPresupuestoService presupuesto;
  @Autowired private ResumenPresupuestoService resumen;
  @Autowired private MockMvc mvc;
  @Autowired private JwtService jwt;
  @Autowired private RelojPruebas reloj;

  @ParameterizedTest(name = "edición: {0}")
  @ValueSource(booleans = {false, true})
  void escribeLaFechaFinancieraExplicitaAunqueNoExistaEnLaJVM(boolean editar) throws Exception {
    var t = titular();
    long id = movimientos.crearMovimiento(t.usuario(),
        new MovimientoRequest("Ingreso original", BigDecimal.TEN, TipoMovimiento.INGRESO,
            editar ? OTRA : FECHA, t.sobre(), null)).id();
    if (editar) {
      movimientos.actualizarMovimiento(t.usuario(), id,
          new MovimientoRequest("Ingreso editado", BigDecimal.TEN, TipoMovimiento.INGRESO, FECHA, t.sobre(), null));
    }

    assertAll(
        () -> assertThat(jdbc.sql("SELECT fecha::text FROM movimientos WHERE id=:id")
            .param("id", id).query(String.class).single()).isEqualTo(FECHA.toString()),
        () -> assertThat(movimientos.obtenerMovimiento(t.usuario(), id).fecha()).isEqualTo(FECHA),
        () -> comprobarRest(t, id));
  }

  @Test
  void leeUnaFechaExistentePorHibernateRestYLaUnionNativaDelHistorial() {
    var t = titular();
    long id = jdbc.sql("""
        INSERT INTO movimientos(usuario_id,sobre_id,tipo,importe,concepto,fecha)
        VALUES (:u,:s,'GASTO',20,'Gasto de diciembre', DATE '2011-12-30') RETURNING id
        """).param("u", t.usuario()).param("s", t.sobre()).query(Long.class).single();
    jdbc.sql("""
        INSERT INTO movimientos_presupuesto(operacion_id,usuario_id,sobre_id,tipo,importe,concepto,fecha)
        VALUES (nextval('operacion_presupuesto_seq'),:u,:s,'ASIGNACION',25,'Dotación de diciembre',DATE '2011-12-30')
        """).param("u", t.usuario()).param("s", t.sobre()).update();

    assertAll(
        () -> assertThat(movimientos.obtenerMovimiento(t.usuario(), id).fecha()).isEqualTo(FECHA),
        () -> comprobarRest(t, id),
        () -> assertThat(historial.consultarHistorialSobre(t.usuario(), t.sobre(), PageRequest.of(0, 10)))
            .hasSize(2).allSatisfy(fila -> assertThat(fila.getFecha()).isEqualTo(FECHA)),
        () -> assertThat(presupuesto.consultarHistorialSobre(t.usuario(), t.sobre(), 0))
            .hasSize(2).allSatisfy(fila -> assertThat(fila.fecha()).isEqualTo(FECHA)),
        () -> {
          try (var alcance = reloj.fijar(Instant.parse("2011-12-30T12:00:00Z"))) {
            assertThat(resumen.consultarResumen(t.usuario()).sobres()).singleElement().satisfies(sobre -> {
              assertThat(sobre.gastadoMes()).isEqualByComparingTo("20");
              assertThat(sobre.saldo()).isEqualByComparingTo("5");
            });
          }
        });
  }

  private void comprobarRest(Titular t, long id) throws Exception {
    mvc.perform(get("/api/movimientos/{id}", id)
        .header("Authorization", "Bearer " + jwt.generarToken(t.usuario(), t.email())))
        .andExpect(status().isOk()).andExpect(jsonPath("$.fecha").value(FECHA.toString()));
  }

  private Titular titular() {
    String email = "m5-fecha-" + UUID.randomUUID() + "@example.test";
    long u = jdbc.sql("""
        INSERT INTO usuarios(nombre,email,contrasena) VALUES ('Titular M5',:email,'fixture-sintetico') RETURNING id
        """).param("email", email).query(Long.class).single();
    long s = jdbc.sql("INSERT INTO sobres(usuario_id,nombre) VALUES (:u,'Sobre M5') RETURNING id")
        .param("u", u).query(Long.class).single();
    return new Titular(u, s, email);
  }

  private record Titular(long usuario, long sobre, String email) {}
}
