package dev.barrikeit.security.auth;

import dev.barrikeit.core.exception.UnauthorizedException;
import dev.barrikeit.core.security.config.SecurityProperties;
import dev.barrikeit.core.security.rest.dto.JwtDto;
import dev.barrikeit.core.security.rest.dto.LoginDto;
import dev.barrikeit.core.security.rest.dto.RegisterDto;
import dev.barrikeit.core.security.service.UserSessionService;
import dev.barrikeit.core.security.util.JwtUtil;
import dev.barrikeit.service.dto.RoleDto;
import dev.barrikeit.service.dto.UserDto;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application authentication service.
 *
 * <p>Extends the core {@link dev.barrikeit.core.security.service.AuthService} — {@code logout}
 * is inherited unchanged. {@code login} and {@code refresh} do the same as core's, but open the session
 * while the account is locked, so that a ban at the same time ends it (brute-force lockout lives in
 * {@link BasicUserDetailsService#authenticate}). The rest is application-specific behaviour:
 * registration with email + verification code, email verification, and session check.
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

  @Override
  public JwtDto login(LoginDto dto) {
    return userDetailsService.authenticate(dto.getUsername(), dto.getPassword(), this::openSession);
  }

  /** In one transaction: core reads the account, which locks it, and then opens the session. */
  @Override
  @Transactional
  public JwtDto refresh(String accessToken, String refreshToken) {
    return super.refresh(accessToken, refreshToken);
  }

  /** Registers a new user with the default role, returning the verification code of the email. */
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

  /** Verifies and activates a user account with the code of the registration email. */
  public void verify(String verificationCode) {
    userDetailsService.verify(verificationCode);
  }

  /**
   * Validates that a token is an access token and its session is still active (not revoked). Any
   * other failure, such as one of the database, is not the session's fault and is not a 401.
   */
  public JwtDto checkSession(String accessToken) {
    Claims claims;
    UUID userId;
    try {
      claims = jwtUtil.parseToken(accessToken);
      userId = JwtUtil.userId(claims);
    } catch (ExpiredJwtException e) {
      throw new UnauthorizedException("exception.auth.token-expired");
    } catch (JwtException | IllegalArgumentException e) {
      throw new UnauthorizedException("exception.auth.token-invalid");
    }
    if (JwtUtil.isRefreshToken(claims) || !sessionService.validateToken(userId, claims.getId())) {
      throw new UnauthorizedException("exception.auth.token-invalid");
    }
    return JwtDto.builder().token(accessToken).expireAt(claims.getExpiration()).build();
  }
}
