package dev.barrikeit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.barrikeit.core.security.config.SecurityProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ConfigurableApplicationContext;

/** The JWT settings of each profile. generic-rest and generic-ws must have the same. */
class JwtSettingsTest {

  private static final String DEV_SECRET = "dev-only-secret-never-use-in-production-0123456789";
  private static final String SECRET = "a-secret-of-this-test-with-over-32-characters";

  @Test
  void devIsTheDefaultAndHasItsOwnSecret() {
    for (String[] profiles : new String[][] {{}, {"dev"}}) {
      try (ConfigurableApplicationContext app = start("", profiles)) {
        assertJwt(app, DEV_SECRET, 86400);
        assertThat(app.getEnvironment().getProperty("server.servlet.context-path")).isNotEqualTo("/");
      }
    }
  }

  @Test
  void prodTakesTheSecretFromTheEnvironment() {
    try (ConfigurableApplicationContext app = start("--JWT_SECRET=" + SECRET, "prod")) {
      assertJwt(app, SECRET, 600);
      assertThat(app.getEnvironment().getProperty("server.servlet.context-path")).isEqualTo("/");
    }
  }

  @Test
  void withoutASecretOnlyDevStarts() {
    for (String profile : new String[] {"prod", "staging"}) {
      // blank, in case the machine that runs the tests has the variable
      for (String secret : new String[] {"--JWT_SECRET=", "--security.jwt.secret=${NOT_SET}"}) {
        assertThatThrownBy(() -> start(secret, profile))
            .rootCause()
            .hasMessageContaining("security.jwt.secret is required");
      }
    }
  }

  private static void assertJwt(ConfigurableApplicationContext app, String secret, long expiration) {
    SecurityProperties.JwtProperties jwt = app.getBean(SecurityProperties.class).getJwt();
    if (System.getenv("JWT_SECRET") == null) assertThat(jwt.getSecret()).isEqualTo(secret);
    assertThat(jwt.getIssuer()).isEqualTo("keit");
    assertThat(jwt.getExpiration()).isEqualTo(expiration);
    assertThat(jwt.getExpirationRefresh()).isEqualTo(604800);
  }

  private static ConfigurableApplicationContext start(String argument, String... profiles) {
    return new SpringApplicationBuilder(Settings.class)
        .web(WebApplicationType.NONE)
        .profiles(profiles)
        .run(argument.isEmpty() ? new String[0] : new String[] {argument});
  }

  @EnableConfigurationProperties(SecurityProperties.class)
  static class Settings {}
}
