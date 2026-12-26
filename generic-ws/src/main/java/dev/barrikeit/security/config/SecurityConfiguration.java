package dev.barrikeit.security.config;

import dev.barrikeit.core.security.config.SecurityExceptionHandler;
import dev.barrikeit.core.security.config.SecurityProperties;
import dev.barrikeit.core.security.config.WebSocketSecurityConfiguration;
import dev.barrikeit.config.ApplicationProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.util.StringUtils;

/**
 * Application WebSocket security configuration.
 *
 * <p>Extends the core {@link WebSocketSecurityConfiguration} base — authentication is performed at
 * the STOMP channel level by {@code JwtChannelInterceptor} (wired by core), so this only
 * secures the HTTP surface (handshake, health, version), security headers and CORS.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity // enables @PreAuthorize on @MessageMapping methods
@Import(SecurityExceptionHandler.class)
@ConditionalOnProperty(name = "security.enabled", havingValue = "true", matchIfMissing = true)
public class SecurityConfiguration extends WebSocketSecurityConfiguration {

  private final ApplicationProperties.ServerProperties serverProperties;

  public SecurityConfiguration(
      ApplicationProperties.ServerProperties serverProperties,
      SecurityProperties securityProperties,
      SecurityExceptionHandler exceptionHandler) {
    super(securityProperties, exceptionHandler);
    this.serverProperties = serverProperties;
  }

  @Override
  protected String apiPath() {
    return serverProperties.getServlet().getApiPath();
  }

  /** Adds the health check, because monitoring tools have no login. */
  @Override
  protected String[] publicEndpoints() {
    return StringUtils.concatenateStringArrays(
        super.publicEndpoints(),
        new String[] {
          "/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness"
        });
  }
}
