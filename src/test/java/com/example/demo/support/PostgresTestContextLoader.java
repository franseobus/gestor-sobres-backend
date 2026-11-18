package com.example.demo.support;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.boot.support.EnvironmentPostProcessorApplicationListener;
import org.springframework.boot.test.context.SpringBootContextLoader;
import org.springframework.context.ApplicationListener;
import org.springframework.core.Ordered;
import org.springframework.core.env.CommandLinePropertySource;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

public final class PostgresTestContextLoader extends SpringBootContextLoader {

  static final String TEST_CONFIG_SOURCE = "postgresIntegrationTestConfig";

  @Override
  protected SpringApplication getSpringApplication() {
    SpringApplication application = super.getSpringApplication();
    application.addListeners(new TestConfigListener());
    return application;
  }

  private static final class TestConfigListener
      implements ApplicationListener<ApplicationEnvironmentPreparedEvent>, Ordered {

    @Override
    public int getOrder() {
      // Ejecutar antes de que Spring procese Config Data o SPRING_APPLICATION_JSON.
      return EnvironmentPostProcessorApplicationListener.DEFAULT_ORDER - 1;
    }

    @Override
    public void onApplicationEvent(ApplicationEnvironmentPreparedEvent event) {
      MutablePropertySources sources = event.getEnvironment().getPropertySources();
      filter(sources, StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
      filter(sources, StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
      filter(sources, CommandLinePropertySource.COMMAND_LINE_PROPERTY_SOURCE_NAME);
      sources.addFirst(new MapPropertySource(TEST_CONFIG_SOURCE,
          Map.of("spring.config.location", "classpath:/test-config/")));
    }

    private void filter(MutablePropertySources sources, String name) {
      if (sources.get(name) instanceof EnumerablePropertySource<?> source) {
        Map<String, Object> allowed = new LinkedHashMap<>();
        for (String key : source.getPropertyNames()) {
          if (!isExternalIntegrationProperty(key)) {
            allowed.put(key, source.getProperty(key));
          }
        }
        sources.replace(name, source instanceof SystemEnvironmentPropertySource
            ? new SystemEnvironmentPropertySource(name, allowed)
            : new MapPropertySource(name, allowed));
      }
    }

    private boolean isExternalIntegrationProperty(String key) {
      String name = key.toLowerCase(Locale.ROOT).replace('_', '.');
      return name.startsWith("spring.config.") || name.startsWith("spring.profiles.")
          || name.startsWith("spring.datasource.") || name.startsWith("spring.flyway.")
          || name.startsWith("spring.jpa.") || name.startsWith("spring.sql.init.")
          || name.startsWith("spring.test.database.") || name.startsWith("app.jwt.")
          || name.startsWith("spring.main.") || name.equals("spring.application.json")
          || name.equals("spring.autoconfigure.exclude");
    }
  }
}
