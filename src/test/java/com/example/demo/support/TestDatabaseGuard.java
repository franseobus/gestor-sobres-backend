package com.example.demo.support;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.BeanDefinitionStoreException;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.ConfigurableEnvironment;

@AutoConfiguration
class TestDatabaseGuard {

  static final String ISOLATION_REQUIRED =
      "Las pruebas con JDBC o Flyway requieren @IsolatedPostgres y su contenedor PostgreSQL.";

  @Bean
  static BeanFactoryPostProcessor requireIsolatedDatabase(ConfigurableEnvironment environment) {
    return beanFactory -> {
      boolean usesDatabase = beanFactory.getBeanNamesForType(DataSource.class, true, false).length > 0
          || beanFactory.getBeanNamesForType(Flyway.class, true, false).length > 0;
      boolean isolated = environment.getPropertySources().contains(PostgresTestContextLoader.TEST_CONFIG_SOURCE)
          && beanFactory.getBeanNamesForType(PostgresTestConfiguration.class, true, false).length > 0;
      if (usesDatabase && !isolated) {
        throw new BeanDefinitionStoreException(ISOLATION_REQUIRED);
      }
    };
  }
}
