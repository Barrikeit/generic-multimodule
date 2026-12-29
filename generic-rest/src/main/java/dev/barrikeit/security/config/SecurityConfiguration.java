package dev.barrikeit.security.config;

import dev.barrikeit.core.security.config.CorsSupport;
import dev.barrikeit.core.security.config.SecurityExceptionHandler;
import dev.barrikeit.core.security.config.SecurityHeaders;
import dev.barrikeit.core.security.config.SecurityProperties;
import dev.barrikeit.config.ApplicationProperties;
import dev.barrikeit.core.security.filter.AppHeaderValidatorFilter;
import dev.barrikeit.core.security.filter.JwtFilter;
import dev.barrikeit.core.security.filter.RateLimitingFilter;
import dev.barrikeit.core.security.service.UserSessionService;
import dev.barrikeit.core.security.util.JwtUtil;
import dev.barrikeit.model.repository.UserRepository;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfigurationSource;

@Slf4j
@Configuration
@RequiredArgsConstructor
@EnableWebSecurity
@ConditionalOnProperty(name = "security.enabled", havingValue = "true", matchIfMissing = true)
@Import(SecurityExceptionHandler.class)
public class SecurityConfiguration {

  /** Public and without the application header, because monitoring tools have neither. */
  private static final String[] HEALTH_ENDPOINTS = {
    "/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness"
  };

  /** They share one limit for each client address. */
  private static final List<String> RATE_LIMITED =
      List.of(
          "/auth/login",
          "/auth/register",
          "/auth/refresh",
          "/auth/verify",
          "/auth/verify/resend",
          "/auth/password/forgot",
          "/auth/password/reset",
          "/users/me/password");

  private final ApplicationProperties.ServerProperties serverProperties;
  private final SecurityProperties securityProperties;
  private final SecurityExceptionHandler exceptionHandler;
  private final JwtUtil jwtUtil;
  private final UserSessionService userSessionService;
  private final UserRepository userRepository;

  @Bean
  SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
    log.warn("Security Configuration active");
    String apiPath = serverProperties.getServlet().getApiPath();
    http.cors(cors -> cors.configurationSource(corsConfigurationSource()))
        .csrf(AbstractHttpConfigurer::disable)
        .headers(SecurityHeaders.strictExceptSwaggerUi(apiPath + "/public/swagger-ui/**"))
        .sessionManagement(
            sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .exceptionHandling(
            ex ->
                ex.authenticationEntryPoint(exceptionHandler)
                    .accessDeniedHandler(exceptionHandler))
        .authorizeHttpRequests(
            auth ->
                auth
                    // The page of an error that no controller saw, such as a database that fails while
                    // the token is checked: without this it is a 401. Nobody can ask for it directly
                    .dispatcherTypeMatchers(DispatcherType.ERROR)
                    .permitAll()
                    .requestMatchers(SecurityConfiguration::isErrorPageOfASeparateTomcat)
                    .permitAll()
                    .requestMatchers(HttpMethod.OPTIONS, "/**")
                    .permitAll()
                    // Public endpoints
                    .requestMatchers(
                        apiPath + "/public/**",
                        apiPath + "/error/**",
                        apiPath + "/error",
                        apiPath + "/version/**",
                        apiPath + "/version",
                        apiPath + "/auth/**")
                    .permitAll()
                    // Actuator — restricted to the ADM role
                    .requestMatchers(HEALTH_ENDPOINTS)
                    .permitAll()
                    .requestMatchers("/actuator/info")
                    .permitAll()
                    .requestMatchers("/actuator/**")
                    .hasAuthority("ADM")
                    // Domain endpoints
                    // Any change to someone's account. The whole subtree, so that no spelling of the
                    // path is left out
                    .requestMatchers(HttpMethod.PUT, apiPath + "/users/id/**")
                    .hasAuthority("ADM")
                    .requestMatchers(apiPath + "/watchdog/**")
                    .hasAuthority("WTC")
                    // Before /users/{username}, for any logged-in user
                    .requestMatchers(apiPath + "/users/me", apiPath + "/users/me/password")
                    .authenticated()
                    .requestMatchers(apiPath + "/users/id/{id}", apiPath + "/users/{username}")
                    .access(SecurityConfiguration.this::ownAccount)
                    // The list and the search, and any spelling of the ones above that they miss
                    .requestMatchers(apiPath + "/users/**")
                    .hasAuthority("ADM")
                    .requestMatchers(apiPath + "/roles/**")
                    .authenticated()
                    .anyRequest()
                    .authenticated());

    http.addFilterBefore(rateLimitingFilter(), UsernamePasswordAuthenticationFilter.class);
    http.addFilterBefore(appHeaderValidatorFilter(), UsernamePasswordAuthenticationFilter.class);
    http.addFilterAfter(jwtFilter(), AppHeaderValidatorFilter.class);

    return http.build();
  }

  /**
   * There, Spring Boot forwards to the error page, after setting this attribute. A client cannot set
   * it, and any other forward follows the rules.
   */
  private static boolean isErrorPageOfASeparateTomcat(HttpServletRequest request) {
    return request.getDispatcherType() == DispatcherType.FORWARD
        && request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE) != null;
  }

  /** An administrator, or the account of the user. The name of the login is the user's id. */
  private AuthorizationDecision ownAccount(
      Supplier<? extends Authentication> login, RequestAuthorizationContext context) {
    Authentication user = login.get();
    if (user.getAuthorities().stream().anyMatch(role -> "ADM".equals(role.getAuthority()))) {
      return new AuthorizationDecision(true);
    }
    try {
      UUID own = UUID.fromString(user.getName());
      String id = context.getVariables().get("id");
      return new AuthorizationDecision(
          id != null
              ? own.equals(UUID.fromString(id))
              : userRepository.isUsernameOf(own, context.getVariables().get("username")));
    } catch (IllegalArgumentException e) { // not logged in, or that is not an id
      return new AuthorizationDecision(false);
    }
  }

  @Bean
  public CorsConfigurationSource corsConfigurationSource() {
    return CorsSupport.source(securityProperties.getCors(), true);
  }

  @Bean
  public RateLimitingFilter rateLimitingFilter() {
    SecurityProperties.RateLimitProperties rl = securityProperties.getRateLimit();
    if (rl == null) {
      rl = new SecurityProperties.RateLimitProperties();
    }
    return new RateLimitingFilter(
        rl.isEnabled(),
        rl.getCapacity(),
        rl.getRefillTokens(),
        rl.getRefillPeriodMinutes(),
        RATE_LIMITED,
        rl.getTrustedProxies());
  }

  @Bean
  public JwtFilter jwtFilter() {
    return new JwtFilter(jwtUtil, userSessionService);
  }

  @Bean
  public AppHeaderValidatorFilter appHeaderValidatorFilter() {
    return new AppHeaderValidatorFilter(
        serverProperties.getServlet().getApiPath(),
        securityProperties.getAppValidatorFilter(),
        List.of("/public", "/error", "/version", "/actuator/health"));
  }
}
