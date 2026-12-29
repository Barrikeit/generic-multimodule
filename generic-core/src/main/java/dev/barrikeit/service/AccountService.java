package dev.barrikeit.service;

import dev.barrikeit.config.ApplicationProperties;
import dev.barrikeit.core.exception.BadRequestException;
import dev.barrikeit.core.exception.NotFoundException;
import dev.barrikeit.core.exception.UnauthorizedException;
import dev.barrikeit.core.security.service.UserSessionService;
import dev.barrikeit.core.util.TimeUtil;
import dev.barrikeit.core.web.filter.CorrelationIdFilter;
import dev.barrikeit.model.domain.User;
import dev.barrikeit.model.domain.UserSecurity;
import dev.barrikeit.model.repository.UserRepository;
import dev.barrikeit.service.mapper.UserMapper;
import dev.barrikeit.core.util.VerificationCode;
import dev.barrikeit.util.constants.ExceptionConstants;
import dev.barrikeit.util.enums.EmailType;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** What users do with their own account: changing or resetting the password, and asking for codes. */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountService {

  /** Between two emails of the same kind to the same account. */
  private static final Duration EMAIL_INTERVAL = Duration.ofMinutes(1);

  private final UserRepository repository;
  private final UserMapper mapper;
  private final UserCrudService userCrudService;
  private final UserSessionService sessionService;
  private final TransactionTemplate transactions;
  private final ApplicationProperties.AccountProperties accountProperties;
  // Optional: EmailService only exists when mail is configured (@ConditionalOnProperty mail.host).
  private final Optional<EmailService> emailService;

  private final PasswordEncoder passwordEncoder =
      PasswordEncoderFactories.createDelegatingPasswordEncoder();

  // Not a bean, for the same reason as the one of EmailService
  private final ThreadPoolExecutor executor =
      new ThreadPoolExecutor(
          2,
          2,
          0,
          TimeUnit.SECONDS,
          new ArrayBlockingQueue<>(100),
          Thread.ofPlatform()
              .name("account-codes-", 1)
              .daemon()
              .inheritInheritableThreadLocals(false)
              .factory());

  /** Ends all the sessions of the user, including the one that asks for it. */
  public void changePassword(UUID id, String currentPassword, String newPassword) {
    checkLength(newPassword);
    String known =
        repository
            .findCredentialsById(id)
            .map(UserRepository.Credentials::getPassword)
            .orElseThrow(AccountService::sessionEnded);
    if (UserCrudService.isPasswordTooLong(currentPassword)
        || !passwordEncoder.matches(currentPassword, known)) {
      throw new BadRequestException(ExceptionConstants.ERROR_USER_WRONG_PASSWORD);
    }
    if (newPassword.equals(currentPassword)) {
      throw new BadRequestException(ExceptionConstants.ERROR_USER_SAME_PASSWORD);
    }
    String encoded = passwordEncoder.encode(newPassword); // before locking: BCrypt is slow

    transactions.executeWithoutResult(
        status -> {
          User user = lock(id).orElseThrow(AccountService::sessionEnded);
          // A ban, or another change of the password, that came first
          if (sessionService.findUserSessions(id).isEmpty()) {
            throw sessionEnded();
          }
          if (!known.equals(user.getPassword())) {
            throw new BadRequestException(ExceptionConstants.ERROR_USER_WRONG_PASSWORD);
          }
          setPassword(user, encoded);
        });
  }

  /**
   * Also ends the lock of too many failed logins, but not a ban. Any code that does not work gives the
   * same error, which does not repeat it.
   */
  public void resetPassword(String typedCode, String newPassword) {
    checkLength(newPassword);
    String code =
        Optional.ofNullable(typedCode)
            .flatMap(VerificationCode::parse)
            .map(VerificationCode::hash)
            .orElseThrow(AccountService::invalidCode);
    UUID id = repository.findIdByResetCode(code).orElseThrow(AccountService::invalidCode);
    String encoded = passwordEncoder.encode(newPassword); // before locking: BCrypt is slow

    transactions.executeWithoutResult(
        status -> {
          User user =
              lock(id)
                  .filter(found -> code.equals(found.getSecurity().getResetCode()))
                  .filter(found -> isPending(found.getSecurity().getResetCodeExpiresAt()))
                  .orElseThrow(AccountService::invalidCode);
          user.getSecurity().unlock();
          setPassword(user, encoded);
        });
  }

  /**
   * Sends a code to reset the password, if the account is enabled and not banned. The lock of too many
   * failed logins does not matter: the code is one way to end it.
   */
  public void sendResetCode(String email) {
    inBackground(
        email,
        EmailType.RESET_PASSWORD,
        user -> {
          UserSecurity security = user.getSecurity();
          if (!security.isEnabled()
              || security.isBanned()
              || isRecent(security.getResetCodeSentAt())) {
            return;
          }
          String code = newResetCode();
          Duration validity = accountProperties.getResetCodeValidity();
          OffsetDateTime now = TimeUtil.offsetDateTimeNow();
          security.setResetCode(VerificationCode.hash(code));
          security.setResetCodeExpiresAt(now.plus(validity));
          security.setResetCodeSentAt(now);
          sendCode(user, EmailType.RESET_PASSWORD, code, validity);
        });
  }

  /**
   * Sends a new verification code, if the account is waiting for one. An administrator who disables or
   * bans it deletes the code, so without a code it is not waiting. Nor is it once it is old enough to
   * be deleted: whoever has that email can sign up again.
   */
  public void resendVerificationCode(String email) {
    inBackground(
        email,
        EmailType.REGISTER_USER,
        user -> {
          UserSecurity security = user.getSecurity();
          if (security.isEnabled()
              || security.getVerificationToken() == null
              || isRecent(security.getVerificationResentAt())) {
            return;
          }
          Duration validity = userCrudService.getNewCodeValidity(security);
          if (!validity.isPositive()) {
            return;
          }
          userCrudService.setNewVerificationCode(security, validity);
          security.setVerificationResentAt(TimeUtil.offsetDateTimeNow());
          sendCode(
              user,
              EmailType.REGISTER_USER,
              security.getVerificationToken(),
              validity);
        });
  }

  /**
   * In another thread, so that the time of the answer does not reveal whether the account exists. At
   * most 100 requests wait; the ones that don't fit are lost.
   */
  private void inBackground(String email, EmailType type, Consumer<User> action) {
    if (emailService.isEmpty()) {
      log.warn("Email [{}] not sent: there is no mail server (mail.host)", type);
      return;
    }
    Locale locale = LocaleContextHolder.getLocale();
    try {
      executor.execute(
          CorrelationIdFilter.withCurrentId(
              () -> {
                LocaleContextHolder.setLocale(locale); // of the email
                try {
                  transactions.executeWithoutResult(
                      status ->
                          repository.findIdByEmail(email).flatMap(this::lock).ifPresent(action));
                } catch (Exception e) {
                  logFailure(type, e);
                } finally {
                  LocaleContextHolder.resetLocaleContext();
                }
              }));
    } catch (RejectedExecutionException e) {
      logFailure(type, e);
    }
  }

  /** Without the message of the exception, which can quote the address. */
  private static void logFailure(EmailType type, Exception e) {
    log.error("Failed to prepare email [{}]: {}", type, e.getClass().getSimpleName());
  }

  /** Before EmailService stops, so that it can still send what is left. */
  @PreDestroy
  void stop() throws InterruptedException {
    executor.shutdown();
    if (!executor.awaitTermination(3, TimeUnit.SECONDS)) {
      executor.shutdownNow();
      log.error("Failed to prepare some emails: the application is stopping");
    }
  }

  private void sendCode(User user, EmailType type, String code, Duration validity) {
    emailService.ifPresent(es -> es.sendCode(mapper.toDto(user), type, code, validity));
  }

  /** The account, which nobody else can change until the transaction ends. */
  private Optional<User> lock(UUID id) {
    return repository.lockSecurity(id).flatMap(security -> repository.findById(id));
  }

  private void setPassword(User user, String encoded) {
    user.setPassword(encoded);
    user.getSecurity().cancelResetCode();
    sessionService.revokeAll(user.getId());
  }

  /** One that no other account is waiting for: the code alone says which password to reset. */
  private String newResetCode() {
    String code;
    do {
      code = VerificationCode.random();
    } while (repository.existsBySecurityResetCode(VerificationCode.hash(code)));
    return code;
  }

  private static void checkLength(String newPassword) {
    if (UserCrudService.isPasswordTooLong(newPassword)) {
      throw new BadRequestException(ExceptionConstants.ERROR_USER_PASSWORD_TOO_LONG);
    }
  }

  private static boolean isPending(OffsetDateTime expiresAt) {
    return expiresAt != null && expiresAt.isAfter(TimeUtil.offsetDateTimeNow());
  }

  private static boolean isRecent(OffsetDateTime sentAt) {
    return sentAt != null && sentAt.isAfter(TimeUtil.offsetDateTimeNow().minus(EMAIL_INTERVAL));
  }

  private static NotFoundException invalidCode() {
    return new NotFoundException(ExceptionConstants.ERROR_USER_INVALID_CODE);
  }

  private static UnauthorizedException sessionEnded() {
    return new UnauthorizedException("exception.auth.token-invalid");
  }
}
