package dev.barrikeit;

import static org.assertj.core.api.Assertions.assertThat;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.Configuration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationInitializer;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Without spring-boot-starter-flyway the application starts and says nothing, but creates no tables.
 * The other tests cannot notice, because they do not use Flyway.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "spring.datasource.url=jdbc:h2:mem:flyway;INIT=CREATE SCHEMA IF NOT EXISTS generic",
      "spring.datasource.driverClassName=org.h2.Driver",
      "spring.jpa.database=H2",
      "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
      "spring.jpa.hibernate.ddl-auto=create-drop",
      "logging.file.path=target/logs",
      "server.servlet.context-path=/"
    })
class FlywayTest {

  /** The scripts are for PostgreSQL. */
  @TestConfiguration
  static class WithoutRunningTheScripts {
    @Bean
    FlywayMigrationStrategy strategy() {
      return flyway -> {};
    }
  }

  @Autowired Flyway flyway;
  @Autowired FlywayMigrationInitializer initializer; // runs them when the application starts

  @Test
  void flywayIsThereWithTheSettingsOfTheApplication() {
    Configuration settings = flyway.getConfiguration();
    assertThat(settings.getLocations()).extracting(Object::toString).containsExactly("classpath:db");
    assertThat(settings.getTable()).isEqualTo("flyway_schema_history");
    assertThat(settings.isValidateOnMigrate()).isTrue();
    assertThat(settings.isBaselineOnMigrate()).isTrue();
    assertThat(settings.getIgnoreMigrationPatterns()).hasSize(1);
  }
}
