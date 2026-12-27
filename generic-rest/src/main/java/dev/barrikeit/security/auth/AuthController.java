package dev.barrikeit.security.auth;

import dev.barrikeit.core.exception.UnauthorizedException;
import dev.barrikeit.core.rest.Response;
import dev.barrikeit.core.security.rest.dto.JwtDto;
import dev.barrikeit.core.security.rest.dto.LoginDto;
import dev.barrikeit.core.security.rest.dto.RegisterDto;
import dev.barrikeit.core.security.util.JwtConstants;
import dev.barrikeit.service.AccountService;
import dev.barrikeit.service.dto.EmailDto;
import dev.barrikeit.service.dto.ResetPasswordDto;
import dev.barrikeit.util.constants.ExceptionConstants;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.support.MessageSourceAccessor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

@Slf4j
@RestController
@RequestMapping("/auth")
public class AuthController implements AuthApi {

  private final AuthService authService;
  private final AccountService accountService;
  private final MessageSourceAccessor texts;

  public AuthController(
      AuthService authService, AccountService accountService, MessageSourceAccessor texts) {
    this.authService = authService;
    this.accountService = accountService;
    this.texts = texts;
  }

  @PostMapping("/register")
  @Override
  public Response<String> register(@RequestBody @Valid RegisterDto registerDto) {
    return Response.ok(authService.register(registerDto));
  }

  @PutMapping("/verify")
  @Override
  public Response<Void> verify(@RequestParam(name = "t", defaultValue = "") String code) {
    authService.verify(code);
    return Response.noContent(texts.getMessage("auth.verified"));
  }

  @PostMapping("/verify/resend")
  @Override
  public Response<Void> resendVerificationCode(@RequestBody @Valid EmailDto emailDto) {
    accountService.resendVerificationCode(emailDto.getEmail());
    return Response.noContent(texts.getMessage("auth.verification-code-sent"));
  }

  @PostMapping("/password/forgot")
  @Override
  public Response<Void> forgotPassword(@RequestBody @Valid EmailDto emailDto) {
    accountService.sendResetCode(emailDto.getEmail());
    return Response.noContent(texts.getMessage("auth.reset-code-sent"));
  }

  @PutMapping("/password/reset")
  @Override
  public Response<Void> resetPassword(@RequestBody @Valid ResetPasswordDto resetPasswordDto) {
    accountService.resetPassword(resetPasswordDto.getCode(), resetPasswordDto.getNewPassword());
    return Response.noContent(texts.getMessage("auth.password-changed"));
  }

  @PostMapping("/login")
  @Override
  public Response<JwtDto> login(@RequestBody @Valid LoginDto loginDto) {
    return Response.ok(authService.login(loginDto));
  }

  @PostMapping("/refresh")
  @Override
  public Response<JwtDto> refresh(
      HttpServletRequest request,
      @RequestHeader(name = JwtConstants.JWT_REFRESH) String refreshToken) {
    String accessToken = extractToken(request);
    if (!StringUtils.hasText(refreshToken)) {
      throw new UnauthorizedException(ExceptionConstants.ERROR_TOKEN_NOT_PRESENT);
    }
    return Response.ok(authService.refresh(accessToken, refreshToken));
  }

  @PostMapping("/logout")
  @Override
  public Response<Void> logout(HttpServletRequest request) {
    String accessToken = extractToken(request);
    authService.logout(accessToken);
    return Response.noContent(texts.getMessage("auth.logged-out"));
  }

  @PostMapping("/check")
  @Override
  public Response<JwtDto> checkSession(HttpServletRequest request) {
    try {
      String accessToken = extractToken(request);
      return Response.ok(authService.checkSession(accessToken));
    } catch (Exception e) {
      return Response.error(HttpStatus.UNAUTHORIZED, texts.getMessage("auth.unauthorized"));
    }
  }

  private String extractToken(HttpServletRequest request) {
    String header = request.getHeader(HttpHeaders.AUTHORIZATION);
    if (!StringUtils.hasText(header) || !header.startsWith("Bearer ")) {
      throw new UnauthorizedException(ExceptionConstants.ERROR_TOKEN_NOT_PRESENT);
    }
    return header.substring(7);
  }
}
