package dev.barrikeit.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * <b>Configuration Properties Class</b>
 *
 * <p>This class is responsible for reading the database configuration values defined in the
 * application's configuration file (like .yml, .yaml, or .properties). It supports two main
 * approaches for obtaining these values:
 *
 * <ul>
 *   <li>Using {@code @ConfigurationProperties(prefix = "<field>")}: This binds all properties under
 *       the specified prefix directly to the fields of the class. You need to enable this in the
 *       main class by adding {@code @EnableConfigurationProperties(Configuration.class)}.
 *   <li>Using {@code @Value("${<field>.<field>}")}: This directly injects individual values from
 *       the configuration file into the respective fields of this class.
 * </ul>
 *
 * <p>This class uses the {@code @Value} annotation approach to inject different type of properties
 * such as ServerProperties or DatabaseProperties.
 */
public class ApplicationProperties {
  public ApplicationProperties() {}

  @Getter
  @Setter
  @ConfigurationProperties(prefix = "application", ignoreUnknownFields = false)
  public static class GenericProperties {
    private String name;
    private String version;
    private String build;
    private String buildTime;
  }

  @Getter
  @Setter
  @ConfigurationProperties(prefix = "server", ignoreUnknownFields = false)
  public static class ServerProperties {
    private int port;
    private String timeZone;
    private String activeProfile;
    private ServletProperties servlet;

    @Getter
    @Setter
    public static class ServletProperties {
      private String contextPath;
      private String apiPath;
    }
  }

  @Getter
  @Setter
  @Validated
  @ConfigurationProperties(prefix = "accounts", ignoreUnknownFields = false)
  public static class AccountProperties {
    private Duration resetCodeValidity = Duration.ofMinutes(15);
    private Duration verificationCodeValidity = Duration.ofHours(24);

    /** The failed logins in a row that lock an account. At least 1. */
    @Min(1)
    private int maxFailedLogins = 10;

    /** How long that lock lasts, unless an administrator or a new password ends it. At least 1s. */
    @NotNull
    @DurationMin(seconds = 1)
    private Duration lockDuration = Duration.ofMinutes(30);
  }

  @Getter
  @Setter
  @ConfigurationProperties(prefix = "mail", ignoreUnknownFields = false)
  public static class MailProperties {
    private String host;
    private int port;
    private String user;
    private String pass;
    private String from;
    private Properties properties;

    @Getter
    @Setter
    public static class Properties {
      private String protocol;
      private String auth;
      private String starttls;
      private String debug;
    }
  }
}
