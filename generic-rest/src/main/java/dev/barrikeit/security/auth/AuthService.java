package dev.barrikeit.security.auth;

import dev.barrikeit.core.security.config.SecurityProperties;
import dev.barrikeit.core.security.rest.dto.JwtDto;
import dev.barrikeit.core.security.rest.dto.RegisterDto;
import dev.barrikeit.core.security.service.UserSessionService;
import dev.barrikeit.core.security.util.JwtUtil;
import dev.barrikeit.service.dto.RoleDto;
import dev.barrikeit.service.dto.UserDto;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.web.authentication.session.SessionAuthenticationException;
import org.springframework.stereotype.Service;

/**
 * Application authentication service.
 *
 * <p>Extends the core {@link dev.barrikeit.core.security.service.AuthService} — {@code login}, {@code
 * logout} and {@code refresh} are inherited unchanged (brute-force lockout lives in {@link
 * BasicUserDetailsService#authenticate}). Only the application-specific behaviour is added:
 * registration with email + verification token, email verification, and session check.
 *
 * <p>Bean name {@code authService} suppresses core's auto-configured default via {@code
 * @ConditionalOnMissingBean(name="authService")}.
 */
@Service
public class AuthService extends dev.barrikeit.core.security.service.AuthService {

  private final BasicUserDetailsService userDetailsService;
  private final UserSessionService sessionService;
  private final JwtUtil jwtUtil;

  public AuthService(
      SecurityProperties securityProperties,
      BasicUserDetailsService userDetailsService,
      UserSessionService sessionService,
      JwtUtil jwtUtil) {
    super(securityProperties, userDetailsService, sessionService, jwtUtil);
    this.userDetailsService = userDetailsService;
    this.sessionService = sessionService;
    this.jwtUtil = jwtUtil;
  }

  /** Registers a new user with the default role, returning a URL-safe verification token. */
  @Override
  public String register(RegisterDto registerDto) {
    UserDto userDto =
        UserDto.builder()
            .username(registerDto.getUsername())
            .email(registerDto.getEmail())
            .password(registerDto.getPassword())
            .roles(Set.of(RoleDto.builder().code("USR").build()))
            .build();
    return userDetailsService.register(userDto);
  }

  /** Verifies and activates a user account using a verification token. */
  public void verify(String verificationToken) {
    userDetailsService.verify(verificationToken);
  }

  /** Validates that a token is an access token and its session is still active (not revoked). */
  public JwtDto checkSession(String accessToken) {
    if (jwtUtil.isRefreshableToken(accessToken)) {
      throw new SessionAuthenticationException("Sesión no válida");
    }
    UUID userId = jwtUtil.extractUserId(accessToken);
    String jti = jwtUtil.extractJti(accessToken);
    if (!sessionService.validateToken(userId, jti)) {
      throw new SessionAuthenticationException("Sesión no válida");
    }
    return JwtDto.builder()
        .token(accessToken)
        .expireAt(jwtUtil.extractExpirationDate(accessToken))
        .build();
  }
}
