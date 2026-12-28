package dev.barrikeit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.barrikeit.config.ApplicationProperties;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ConfigurableApplicationContext;

/** The settings of the lock after failed logins. */
class AccountSettingsTest {

  @ParameterizedTest
  @ValueSource(
      strings = {
        "max-failed-logins=0", "max-failed-logins=-1", "lock-duration=0s", "lock-duration=-30m"
      })
  void aLockThatWouldNotWorkIsRefused(String setting) {
    assertThatThrownBy(() -> start("--accounts." + setting).close())
        .hasStackTraceContaining(setting.startsWith("max") ? "maxFailedLogins" : "lockDuration");
  }

  @Test
  void byDefaultTenFailedLoginsLockForHalfAnHour() {
    try (ConfigurableApplicationContext app = start()) {
      var accounts = app.getBean(ApplicationProperties.AccountProperties.class);
      assertThat(accounts.getMaxFailedLogins()).isEqualTo(10);
      assertThat(accounts.getLockDuration()).isEqualTo(Duration.ofMinutes(30));
    }
    try (ConfigurableApplicationContext app =
        start("--accounts.max-failed-logins=3", "--accounts.lock-duration=5m")) {
      var accounts = app.getBean(ApplicationProperties.AccountProperties.class);
      assertThat(accounts.getMaxFailedLogins()).isEqualTo(3);
      assertThat(accounts.getLockDuration()).isEqualTo(Duration.ofMinutes(5));
    }
  }

  private static ConfigurableApplicationContext start(String... args) {
    return new SpringApplicationBuilder(Settings.class).web(WebApplicationType.NONE).run(args);
  }

  @EnableConfigurationProperties(ApplicationProperties.AccountProperties.class)
  static class Settings {}
}
