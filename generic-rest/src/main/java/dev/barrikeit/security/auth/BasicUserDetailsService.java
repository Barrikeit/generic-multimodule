package dev.barrikeit.security.auth;

import dev.barrikeit.model.domain.Module;
import dev.barrikeit.model.domain.Role;
import dev.barrikeit.model.domain.User;
import dev.barrikeit.model.repository.UserRepository;
import dev.barrikeit.core.security.data.entity.BasicUserDetails;
import dev.barrikeit.service.dto.UserDto;
import dev.barrikeit.service.UserCrudService;
import dev.barrikeit.core.util.TimeUtil;
import dev.barrikeit.util.constants.ExceptionConstants;
import dev.barrikeit.core.exception.BadRequestException;
import dev.barrikeit.core.exception.NotFoundException;
import dev.barrikeit.core.exception.UnauthorizedException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.stereotype.Service;

/**
 * Application {@link dev.barrikeit.core.security.service.BasicUserDetailsService} — loads users from the
 * application database and maps them to security {@link BasicUserDetails}. Implements the core
 * contract and overrides {@code authenticate} to add brute-force lockout; also carries the
 * application account lifecycle (registration + email verification, automatic lockout).
 */
@Slf4j
@Service
public class BasicUserDetailsService extends dev.barrikeit.core.security.service.BasicUserDetailsService {

  private final UserRepository repository;
  private final UserCrudService userCrudService;

  public BasicUserDetailsService(UserRepository repository, UserCrudService userCrudService) {
    super(PasswordEncoderFactories.createDelegatingPasswordEncoder());
    this.repository = repository;
    this.userCrudService = userCrudService;
  }

  @Override
  protected BasicUserDetails loadDetails(String username) {
    return toDetails(findByUsername(username));
  }

  @Override
  protected BasicUserDetails loadDetailsByCode(UUID userId) {
    return toDetails(
        repository
            .findById(userId)
            .orElseThrow(() -> new NotFoundException(ExceptionConstants.ERROR_NOT_FOUND, userId)));
  }

  /** Adds brute-force lockout on top of the standard credential check. */
  @Override
  public BasicUserDetails authenticate(String username, String rawPassword) {
    User user;
    try {
      user = findByUsername(username);
    } catch (NotFoundException e) {
      throw new UnauthorizedException("exception.auth.bad-credentials");
    }
    // BCrypt would ignore what comes after byte 72 and accept it
    if (UserCrudService.isPasswordTooLong(rawPassword)
        || !passwordEncoder.matches(rawPassword, user.getPassword())) {
      checkAttempts(user);
      throw new UnauthorizedException("exception.auth.bad-credentials");
    }
    if (!user.getSecurity().isEnabled()) {
      throw new UnauthorizedException("exception.auth.account-disabled");
    }
    if (user.getSecurity().isBanned()) {
      throw new UnauthorizedException("exception.auth.account-locked");
    }
    updateLoginDateAndResetAttempts(user);
    return toDetails(user);
  }

  private BasicUserDetails toDetails(User user) {
    return new BasicUserDetails(
        user.getId(),
        user.getUsername(),
        user.getPassword(),
        user.getSecurity().isEnabled(),
        user.getSecurity().isBanned(),
        getRoles(user),
        getAuthorities(user));
  }

  public User findByUsername(final String username) throws NotFoundException {
    return repository
        .findByUsernameEqualsIgnoreCase(username)
        .orElseThrow(
            () -> {
              log.info("Usuario no encontrado");
              return new NotFoundException(ExceptionConstants.ERROR_NOT_FOUND, username);
            });
  }

  /** Returns the verification token, ready to be used in a URL. */
  public String register(final UserDto dto) {
    return URLEncoder.encode(
        userCrudService.save(dto).getSecurity().getVerificationToken(), StandardCharsets.UTF_8);
  }

  public void verify(final String verificationToken) {
    User registeredUser =
        repository
            .findByVerificationToken(verificationToken)
            .orElseThrow(
                () -> new NotFoundException(ExceptionConstants.ERROR_NOT_FOUND, verificationToken));
    if (registeredUser.getSecurity().isEnabled()) {
      throw new BadRequestException(ExceptionConstants.ERROR_USER_ALREADY_ENABLED);
    } else {
      registeredUser.getSecurity().setVerificationToken(null);
      registeredUser.getSecurity().setEnabled(true);
      repository.save(registeredUser);
    }
  }

  public void checkAttempts(final User user) {
    int loginAttempts = user.getSecurity().getLoginAttempts();
    if (loginAttempts < 10) {
      loginAttempts++;
      user.getSecurity().setLoginAttempts(loginAttempts);
    } else {
      banUser(user);
    }
    repository.save(user);
  }

  /**
   * The automatic lockout. It keeps the open sessions on purpose: otherwise, anyone who guesses
   * passwords could log the real user out. An administrator bans with {@code
   * UserCrudService.ban}, which does end them.
   */
  public User banUser(final User user) {
    user.getSecurity().setBanned(Boolean.TRUE);
    user.getSecurity().setBanDate(TimeUtil.offsetDateTimeNow());
    return repository.save(user);
  }

  public User updateLoginDateAndResetAttempts(final User user) {
    return repository.save(resetAttempts(updateLoginDate(user)));
  }

  private User resetAttempts(final User user) {
    user.getSecurity().setBanned(false);
    user.getSecurity().setBanDate(null);
    user.getSecurity().setLoginAttempts(0);
    return user;
  }

  private User updateLoginDate(final User user) {
    user.getSecurity().setLoginDate(TimeUtil.offsetDateTimeNow());
    return user;
  }

  private List<? extends GrantedAuthority> getRoles(User user) {
    List<GrantedAuthority> roles = new ArrayList<>();
    if (user.getRoles() != null) {
      for (Role role : user.getRoles().stream().toList()) {
        roles.add(new SimpleGrantedAuthority((role.getCode())));
      }
    } else {
      return Collections.emptyList();
    }
    return roles;
  }

  private List<? extends GrantedAuthority> getAuthorities(User user) {
    List<GrantedAuthority> authorities = new ArrayList<>();
    if (user.getRoles() != null) {
      for (Role role : user.getRoles().stream().toList()) {
        for (Module modulo : role.getModules().stream().toList()) {
          authorities.add(new SimpleGrantedAuthority(role.getCode() + "_" + modulo.getCode()));
        }
      }
    } else {
      return Collections.emptyList();
    }
    return authorities;
  }
}
