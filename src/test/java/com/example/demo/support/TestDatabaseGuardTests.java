package com.example.demo.support;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.BeanDefinitionStoreException;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;

import com.example.demo.ExpenseManagerApplication;

class TestDatabaseGuardTests {

  @ParameterizedTest
  @ValueSource(classes = {ExpenseManagerApplication.class, JdbcSliceConfiguration.class})
  void rejectsExternalDatabaseBeforeCreatingConnectionsWithoutTestcontainers(Class<?> configuration) {
    String syntheticUrl = "jdbc:postgresql://127.0.0.1:1/synthetic_database";

    assertThatThrownBy(() -> {
      try (var context = new SpringApplicationBuilder(configuration)
          .web(WebApplicationType.NONE)
          .run("--spring.config.location=classpath:/test-config/",
              "--spring.config.additional-location=", "--spring.config.import=",
              "--spring.main.banner-mode=off", "--logging.level.org.springframework.boot.SpringApplication=OFF",
              "--spring.profiles.active=test", "--spring.datasource.url=" + syntheticUrl,
              "--spring.flyway.url=" + syntheticUrl)) {
        // Un arranque inesperado se cierra antes de que falle la aserción.
      }
    }).isInstanceOf(BeanDefinitionStoreException.class)
        .hasMessage(TestDatabaseGuard.ISOLATION_REQUIRED);
  }

  @TestConfiguration(proxyBeanMethods = false)
  @ImportAutoConfiguration(DataSourceAutoConfiguration.class)
  @AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
  static class JdbcSliceConfiguration {}
}
