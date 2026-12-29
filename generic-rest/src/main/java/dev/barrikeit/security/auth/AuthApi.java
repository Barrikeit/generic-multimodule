package dev.barrikeit.security.auth;

import dev.barrikeit.core.rest.Response;
import dev.barrikeit.core.security.rest.dto.JwtDto;
import dev.barrikeit.core.security.rest.dto.LoginDto;
import dev.barrikeit.core.security.rest.dto.RegisterDto;
import dev.barrikeit.core.security.util.JwtConstants;
import dev.barrikeit.service.dto.EmailDto;
import dev.barrikeit.service.dto.ResetPasswordDto;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

@Tag(name = "Authentication", description = "Endpoints for user authentication and session management")
@RequestMapping("/auth")
public interface AuthApi {
  @Operation(summary = "Register a new user",
      description = "Sends an email with a code, for /auth/verify. When nobody has used it in time, registering again"
          + " with the same email replaces the account.")
  @ApiResponses({
      @ApiResponse(responseCode = "200", description = "Registered successfully",
          content = @Content(schema = @Schema(implementation = String.class)))
  })
  @PostMapping("/register")
  Response<String> register(@RequestBody @Valid RegisterDto registerDto);

  @Operation(summary = "Verify an account with the code of its registration email",
      description = "The code has 8 letters and numbers and works once, within 24 hours by default. Lower case, spaces and hyphens are accepted.")
  @ApiResponses({
      @ApiResponse(responseCode = "200", description = "Verified successfully"),
      @ApiResponse(responseCode = "404", description = "The code is not valid, has expired or has already been used"),
      @ApiResponse(responseCode = "429", description = "Too many requests from the same address")
  })
  @PutMapping("/verify")
  Response<Void> verify(
      @Parameter(description = "Code of the registration email", required = true, example = "K7MPX4RT")
      @RequestParam(name = "t", defaultValue = "") String code);

  @Operation(summary = "Ask for another verification code by email",
      description = "The new code replaces the old one. The answer is always the same, and does not say whether the"
          + " account exists or is waiting for a code. At most one email a minute for each account, and none for one"
          + " registered more than 7 days ago, by default: register again instead.")
  @ApiResponses({
      @ApiResponse(responseCode = "200", description = "Request received"),
      @ApiResponse(responseCode = "400", description = "This is not an email address"),
      @ApiResponse(responseCode = "429", description = "Too many requests from the same address")
  })
  @PostMapping("/verify/resend")
  Response<Void> resendVerificationCode(@RequestBody @Valid EmailDto emailDto);

  @Operation(summary = "Ask for a code by email to reset a forgotten password",
      description = "The code lasts 15 minutes by default, and replaces the one before. The answer is always the same,"
          + " and does not say whether the account exists. At most one email a minute for each account.")
  @ApiResponses({
      @ApiResponse(responseCode = "200", description = "Request received"),
      @ApiResponse(responseCode = "400", description = "This is not an email address"),
      @ApiResponse(responseCode = "429", description = "Too many requests from the same address")
  })
  @PostMapping("/password/forgot")
  Response<Void> forgotPassword(@RequestBody @Valid EmailDto emailDto);

  @Operation(summary = "Reset a forgotten password with the code of the email",
      description = "The code has 8 letters and numbers and works once. Lower case, spaces and hyphens are accepted."
          + " Ends all the sessions of the user, and the lock of too many failed logins. It never enables or unbans"
          + " the account.")
  @ApiResponses({
      @ApiResponse(responseCode = "200", description = "Password changed"),
      @ApiResponse(responseCode = "400", description = "The new password is not acceptable. The code still works"),
      @ApiResponse(responseCode = "404", description = "The code is not valid, has expired or has already been used"),
      @ApiResponse(responseCode = "429", description = "Too many requests from the same address")
  })
  @PutMapping("/password/reset")
  Response<Void> resetPassword(@RequestBody @Valid ResetPasswordDto resetPasswordDto);

  @Operation(summary = "Login and obtain JWT tokens",
      description = "By default, 10 wrong passwords in a row lock the account for 30 minutes. Meanwhile the right one"
          + " gets the same answer as a wrong one. The open sessions go on.")
  @ApiResponses({
      @ApiResponse(responseCode = "200", description = "Authenticated",
          content = @Content(schema = @Schema(implementation = JwtDto.class))),
      @ApiResponse(responseCode = "401", description = "Wrong username or password, or the account is disabled or banned"),
      @ApiResponse(responseCode = "429", description = "Too many requests from the same address")
  })
  @PostMapping("/login")
  Response<JwtDto> login(@RequestBody @Valid LoginDto loginDto);

  @Operation(summary = "Refresh access token using refresh token", security = {@SecurityRequirement(name = "bearerAuth")})
  @ApiResponses({
      @ApiResponse(responseCode = "200", description = "Refreshed",
          content = @Content(schema = @Schema(implementation = JwtDto.class)))
  })
  @PostMapping("/refresh")
  Response<JwtDto> refresh(
      HttpServletRequest request,
      @Parameter(description = "Refresh token", required = true)
      @RequestHeader(name = JwtConstants.JWT_REFRESH) String refreshToken);

  @Operation(summary = "Logout current session", security = {@SecurityRequirement(name = "bearerAuth")})
  @ApiResponses({
      @ApiResponse(responseCode = "200", description = "Logged out")
  })
  @PostMapping("/logout")
  Response<Void> logout(HttpServletRequest request);

  @Operation(summary = "Check current session and return user info", security = {@SecurityRequirement(name = "bearerAuth")})
  @ApiResponses({
      @ApiResponse(responseCode = "200", description = "Active session",
          content = @Content(schema = @Schema(implementation = JwtDto.class))),
      @ApiResponse(responseCode = "401", description = "The token is missing, expired or not valid, or its session has ended")
  })
  @PostMapping("/check")
  Response<JwtDto> checkSession(HttpServletRequest request);
}
