package dev.barrikeit.security.auth;

import dev.barrikeit.config.ApplicationProperties;
import dev.barrikeit.model.domain.Module;
import dev.barrikeit.model.domain.Role;
import dev.barrikeit.model.domain.User;
import dev.barrikeit.model.domain.UserSecurity;
import dev.barrikeit.model.repository.UserRepository;
import dev.barrikeit.core.security.data.entity.BasicUserDetails;
import dev.barrikeit.service.dto.UserDto;
import dev.barrikeit.service.UserCrudService;
import dev.barrikeit.core.util.TimeUtil;
import dev.barrikeit.core.util.VerificationCode;
import dev.barrikeit.util.constants.ExceptionConstants;
import dev.barrikeit.core.exception.NotFoundException;
import dev.barrikeit.core.exception.UnauthorizedException;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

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
  private final TransactionTemplate transactions;
  private final ApplicationProperties.AccountProperties accountProperties;

  public BasicUserDetailsService(
      UserRepository repository,
      UserCrudService userCrudService,
      TransactionTemplate transactions,
      ApplicationProperties.AccountProperties accountProperties) {
    super(PasswordEncoderFactories.createDelegatingPasswordEncoder());
    this.repository = repository;
    this.userCrudService = userCrudService;
    this.transactions = transactions;
    this.accountProperties = accountProperties;
  }

  @Override
  protected BasicUserDetails loadDetails(String username) {
    return toDetails(findByUsername(username));
  }

  /** Called when a session is renewed: in the same transaction, a ban has to wait until it is. */
  @Override
  protected BasicUserDetails loadDetailsByCode(UUID userId) {
    return transactions.execute(
        status ->
            lock(userId)
                .map(this::toDetails)
                .orElseThrow(() -> new NotFoundException(ExceptionConstants.ERROR_NOT_FOUND, userId)));
  }

  /** Adds brute-force lockout on top of the standard credential check. */
  @Override
  public BasicUserDetails authenticate(String username, String rawPassword) {
    return authenticate(username, rawPassword, Function.identity());
  }

  /**
   * The same, and opens the session in the same transaction, so that a ban has to wait and then ends
   * it.
   */
  public <T> T authenticate(
      String username, String rawPassword, Function<BasicUserDetails, T> openSession) {
    while (true) {
      UserRepository.Credentials known =
          repository
              .findCredentialsByUsername(username)
              .orElseThrow(() -> unknownUser(rawPassword));
      // Before locking the account: BCrypt is slow. It would also ignore what comes after byte 72
      // and accept it
      boolean matches =
          !UserCrudService.isPasswordTooLong(rawPassword)
              && passwordEncoder.matches(rawPassword, known.getPassword());
      // The failures are returned and not thrown, which would undo their count
      Supplier<T> answer =
          transactions.execute(
              status -> {
                User user = lock(known.getId()).orElseThrow(BasicUserDetailsService::badCredentials);
                return known.getPassword().equals(user.getPassword())
                    ? answer(user, matches, openSession)
                    : null;
              });
      if (answer != null) {
        return answer.get();
      }
      // The password has just changed: check the new one
    }
  }

  private <T> Supplier<T> answer(
      User user, boolean matches, Function<BasicUserDetails, T> openSession) {
    if (!matches) {
      countFailedLogin(user.getSecurity());
      return () -> {
        throw badCredentials();
      };
    }
    if (!user.getSecurity().isEnabled()) {
      return () -> {
        throw new UnauthorizedException("exception.auth.account-disabled");
      };
    }
    if (user.getSecurity().isBanned()) {
      return () -> {
        throw new UnauthorizedException("exception.auth.account-locked");
      };
    }
    // After a ban, whose answer is then the same with a lock or without
    OffsetDateTime now = TimeUtil.offsetDateTimeNow();
    if (user.getSecurity().isLockedAt(now)) {
      return () -> {
        throw badCredentials(); // or whoever is guessing would know that this is the password
      };
    }
    user.getSecurity().setLoginDate(now);
    user.getSecurity().unlock();
    T session = openSession.apply(toDetails(user));
    return () -> session;
  }

  /** As slow as a wrong password. */
  private UnauthorizedException unknownUser(String rawPassword) {
    if (!UserCrudService.isPasswordTooLong(rawPassword)) {
      checkUnknownUser(rawPassword);
    }
    return badCredentials();
  }

  private static UnauthorizedException badCredentials() {
    return new UnauthorizedException("exception.auth.bad-credentials");
  }

  /** The account, which nobody else can change until the transaction ends. */
  private Optional<User> lock(UUID id) {
    return repository.lockSecurity(id).flatMap(security -> repository.findById(id));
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

  /** Returns the verification code. */
  public String register(final UserDto dto) {
    try {
      return userCrudService.save(dto).getSecurity().getVerificationToken();
    } catch (DataIntegrityViolationException e) {
      userCrudService.rejectTaken(dto); // by another sign-up at the same time: the usual error
      throw e;
    }
  }

  /** Any code that does not work gives the same error, which does not repeat it. */
  public void verify(final String verificationCode) {
    String code = VerificationCode.parse(verificationCode).orElseThrow(BasicUserDetailsService::invalidCode);
    transactions.executeWithoutResult(
        status -> {
          UserSecurity security =
              repository
                  .findIdByVerificationToken(code)
                  .flatMap(repository::lockSecurity)
                  .filter(found -> code.equals(found.getVerificationToken()))
                  .filter(found -> !found.isEnabled())
                  .filter(found -> !isCodeExpired(found))
                  .orElseThrow(BasicUserDetailsService::invalidCode);
          security.cancelVerificationCode();
          security.setEnabled(true);
        });
  }

  private static NotFoundException invalidCode() {
    return new NotFoundException(ExceptionConstants.ERROR_USER_INVALID_CODE);
  }

  private boolean isCodeExpired(UserSecurity security) {
    return security.isCodeExpiredAt(
        TimeUtil.offsetDateTimeNow(), accountProperties.getUnverifiedRetention());
  }

  /**
   * Counts a failed login, and locks the account if there are too many in a row. Does nothing while it
   * is locked, or anyone could keep it locked for ever, nor if an administrator has banned it.
   *
   * <p>The lock leaves the sessions open and lets them be renewed, on purpose: otherwise, anyone who
   * guesses passwords could log the real user out.
   */
  private void countFailedLogin(UserSecurity security) {
    OffsetDateTime now = TimeUtil.offsetDateTimeNow();
    if (security.isBanned() || security.isLockedAt(now)) {
      return;
    }
    if (security.getLockedUntil() != null) {
      security.unlock(); // that lock has ended
    }
    security.setLoginAttempts(security.getLoginAttempts() + 1);
    if (security.getLoginAttempts() >= accountProperties.getMaxFailedLogins()) {
      security.setLockedUntil(now.plus(accountProperties.getLockDuration()));
    }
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
