package dev.barrikeit.rest;

import dev.barrikeit.core.rest.Response;
import dev.barrikeit.service.dto.BanDto;
import dev.barrikeit.service.dto.ChangePasswordDto;
import dev.barrikeit.service.dto.UserDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

@Tag(name = "Users (CRUD)", description = "CRUD related endpoints for users")
@SecurityRequirement(name = "bearerAuth")
@RequestMapping("/users")
public interface UserCrudApi {

  String OWN_ACCOUNT = "ADM can read any user, and the others only their own account";

  @Operation(summary = "List users", description = "Disabled in this API. Only for ADM")
  @ApiResponse(responseCode = "403", description = "Endpoint disabled")
  @GetMapping(params = {"!page", "!size", "!sort", "!search"})
  Response<List<UserDto>> findAll();

  @Operation(summary = "The logged-in user")
  @ApiResponse(
      responseCode = "200",
      description = "Found",
      content = @Content(schema = @Schema(implementation = UserDto.class)))
  @GetMapping("/me")
  Response<UserDto> me(@Parameter(hidden = true) Authentication authentication);

  @Operation(
      summary = "Change one's own password",
      description = "Ends all the sessions of the user, including this one: log in again")
  @ApiResponse(responseCode = "200", description = "Password changed")
  @ApiResponse(
      responseCode = "400",
      description = "The current password is not correct, or the new one is not acceptable")
  @ApiResponse(responseCode = "429", description = "Too many requests from the same address")
  @PutMapping("/me/password")
  Response<Void> changePassword(
      @Parameter(hidden = true) Authentication authentication,
      @RequestBody @Valid ChangePasswordDto dto);

  @Operation(summary = "Find user by id", description = OWN_ACCOUNT)
  @ApiResponse(responseCode = "403", description = "Someone else's account, or it does not exist")
  @ApiResponse(
      responseCode = "200",
      description = "Found",
      content = @Content(schema = @Schema(implementation = UserDto.class)))
  @GetMapping("/id/{id}")
  Response<UserDto> findById(@PathVariable("id") UUID id);

  @Operation(summary = "Find user by username", description = OWN_ACCOUNT)
  @ApiResponse(responseCode = "403", description = "Someone else's account, or it does not exist")
  @ApiResponse(
      responseCode = "200",
      description = "Found",
      content = @Content(schema = @Schema(implementation = UserDto.class)))
  @GetMapping("/{username}")
  Response<UserDto> findByUsername(@PathVariable("username") String username);

  @Operation(summary = "Disable a user", description = "Only for ADM, and not on oneself. Ends all the sessions of the user")
  @ApiResponse(
      responseCode = "200",
      description = "The updated user",
      content = @Content(schema = @Schema(implementation = UserDto.class)))
  @PutMapping("/id/{id}/disable")
  Response<UserDto> disable(@PathVariable("id") UUID id);

  @Operation(summary = "Enable a user", description = "Only for ADM")
  @ApiResponse(
      responseCode = "200",
      description = "The updated user",
      content = @Content(schema = @Schema(implementation = UserDto.class)))
  @PutMapping("/id/{id}/enable")
  Response<UserDto> enable(@PathVariable("id") UUID id);

  @Operation(summary = "Ban a user", description = "Only for ADM, and not on oneself. Ends all the sessions of the user")
  @ApiResponse(
      responseCode = "200",
      description = "The updated user",
      content = @Content(schema = @Schema(implementation = UserDto.class)))
  @PutMapping("/id/{id}/ban")
  Response<UserDto> ban(
      @PathVariable("id") UUID id,
      @RequestBody(required = false) @Valid BanDto ban);

  @Operation(summary = "Lift a ban, and the lock of too many failed logins", description = "Only for ADM")
  @ApiResponse(
      responseCode = "200",
      description = "The updated user",
      content = @Content(schema = @Schema(implementation = UserDto.class)))
  @PutMapping("/id/{id}/unban")
  Response<UserDto> unban(@PathVariable("id") UUID id);
}
