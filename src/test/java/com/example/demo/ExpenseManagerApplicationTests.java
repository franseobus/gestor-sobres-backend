package com.example.demo;

import static org.assertj.core.api.Assertions.assertThat;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationState;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.example.demo.gasto.GastoRecurrenteEjecucionService;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionService;
import com.example.demo.presupuesto.AsignacionMensualService;
import com.example.demo.support.IsolatedPostgres;

@SpringBootTest
@IsolatedPostgres
class ExpenseManagerApplicationTests {

  @Test
  void contextLoadsWithIsolatedPostgres(
      @Autowired ApplicationContext context,
      @Autowired PostgreSQLContainer postgres,
      @Autowired DataSource dataSource,
      @Autowired Flyway flyway) throws Exception {
    assertThat(context.getEnvironment().getActiveProfiles()).containsExactly("test");
    assertThat(context.getBeansOfType(EjecucionRecurrentesOrquestador.class)).isEmpty();
    assertThat(context.getBean(GastoRecurrenteEjecucionService.class)).isNotNull();
    assertThat(context.getBean(IngresoRecurrenteEjecucionService.class)).isNotNull();
    assertThat(context.getBean(AsignacionMensualService.class)).isNotNull();

    try (var connection = dataSource.getConnection()) {
      assertThat(postgres.isRunning()).isTrue();
      assertThat(connection.getMetaData().getURL()).isEqualTo(postgres.getJdbcUrl());

      try (var statement = connection.createStatement();
          var result = statement.executeQuery("SELECT current_database(), current_setting('server_version_num')")) {
        assertThat(result.next()).isTrue();
        assertThat(result.getString(1)).isEqualTo(postgres.getDatabaseName());
        assertThat(result.getString(2)).isEqualTo("180006");
      }
    }

    try (var connection = flyway.getConfiguration().getDataSource().getConnection()) {
      assertThat(connection.getMetaData().getURL()).isEqualTo(postgres.getJdbcUrl());
    }
    var migrations = flyway.info();
    assertThat(migrations.applied()).isNotEmpty()
        .allMatch(migration -> migration.getState() == MigrationState.SUCCESS);
    assertThat(migrations.pending()).isEmpty();
  }
}
