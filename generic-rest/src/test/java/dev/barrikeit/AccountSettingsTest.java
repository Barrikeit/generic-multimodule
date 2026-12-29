package dev.barrikeit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.barrikeit.config.ApplicationProperties;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ConfigurableApplicationContext;

/** The settings of the lock after failed logins, and of the accounts that nobody verifies. */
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

  /** Never a silent deletion before time: whoever wrote the setting has to correct it. */
  @ParameterizedTest
  @CsvSource({
    "--accounts.unverified-retention=0s, unverifiedRetention",
    "--accounts.unverified-retention=-7d, unverifiedRetention",
    "--accounts.unverified-retention=7, unverifiedRetention", // milliseconds
    "--accounts.unverified-retention=23h, must not be shorter than accounts.verification-code-validity",
    "--accounts.unverified-retention=week, unverified-retention",
    "--accounts.verification-code-validity=0s, verificationCodeValidity",
    "--accounts.verification-code-validity=-1h, verificationCodeValidity",
    "--accounts.verification-code-validity=8d, must not be shorter than accounts.verification-code-validity",
    "--accounts.delete-unverified=nope, delete-unverified"
  })
  void aDeletionThatMakesNoSenseIsRefused(String setting, String text) {
    assertThatThrownBy(() -> start(setting).close()).hasStackTraceContaining(text);
  }

  @Test
  void byDefaultUnverifiedAccountsAreDeletedAfterAWeek() {
    try (ConfigurableApplicationContext app = start()) {
      var accounts = app.getBean(ApplicationProperties.AccountProperties.class);
      assertThat(accounts.getVerificationCodeValidity()).isEqualTo(Duration.ofHours(24));
      assertThat(accounts.getUnverifiedRetention()).isEqualTo(Duration.ofDays(7));
      assertThat(accounts.isDeleteUnverified()).isTrue();
    }
    try (ConfigurableApplicationContext app =
        start("--accounts.unverified-retention=24h", "--accounts.delete-unverified=false")) {
      var accounts = app.getBean(ApplicationProperties.AccountProperties.class);
      assertThat(accounts.getUnverifiedRetention()).isEqualTo(Duration.ofHours(24));
      assertThat(accounts.isDeleteUnverified()).isFalse();
    }
  }

  private static ConfigurableApplicationContext start(String... args) {
    return new SpringApplicationBuilder(Settings.class).web(WebApplicationType.NONE).run(args);
  }

  @EnableConfigurationProperties(ApplicationProperties.AccountProperties.class)
  static class Settings {}
}
