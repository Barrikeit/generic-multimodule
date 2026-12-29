package dev.barrikeit.service;

import dev.barrikeit.config.ApplicationProperties;
import dev.barrikeit.core.web.filter.CorrelationIdFilter;
import dev.barrikeit.service.dto.UserDto;
import dev.barrikeit.util.enums.EmailType;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "mail.host")
public class EmailService {

  private final JavaMailSender mailSender;
  private final ApplicationProperties.MailProperties mailProperties;
  private final MessageSource messageSource;

  // Not a bean: Spring would use it for @Async or in place of the application's own executor.
  // Ordinary threads, because in Java 21 JavaMail blocks the ones that carry the virtual threads
  private final ThreadPoolExecutor executor =
      new ThreadPoolExecutor(
          2,
          2,
          0,
          TimeUnit.SECONDS,
          new ArrayBlockingQueue<>(100),
          Thread.ofPlatform()
              .name("email-", 1)
              .daemon()
              .inheritInheritableThreadLocals(false)
              .factory());

  public void sendEmail(UserDto user, EmailType emailType) {
    sendEmail(user, emailType, subject(emailType), body(user, emailType));
  }

  /**
   * REGISTER_USER or RESET_PASSWORD, in the language of the request. Their texts are in generic-rest,
   * in i18n/messages_*.properties.
   */
  public void sendCode(UserDto user, EmailType emailType, String code, Duration validity) {
    String key = emailType == EmailType.RESET_PASSWORD ? "email.reset-password" : "email.register";
    boolean hours = validity.toMinutes() >= 60 && validity.toMinutes() % 60 == 0;
    String duration =
        hours
            ? text("email.hours", validity.toHours())
            : text("email.minutes", validity.toMinutes());
    sendEmail(
        user, emailType, text(key + ".subject"), text(key + ".body", user.getUsername(), code, duration));
  }

  private String text(String key, Object... args) {
    return messageSource.getMessage(key, args, LocaleContextHolder.getLocale());
  }

  /**
   * In another thread: neither the request nor its transaction waits for the mail server. At most 100
   * emails wait; the ones that don't fit are lost. Inside a transaction, only once it is committed.
   */
  public void sendEmail(UserDto user, EmailType emailType, String subject, String body) {
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override
            public void afterCommit() {
              enqueue(user, emailType, subject, body);
            }
          });
    } else {
      enqueue(user, emailType, subject, body);
    }
  }

  private void enqueue(UserDto user, EmailType emailType, String subject, String body) {
    try {
      executor.execute(
          CorrelationIdFilter.withCurrentId(() -> send(user, emailType, subject, body)));
    } catch (RejectedExecutionException e) {
      logFailure(user, emailType, e);
    }
  }

  /** Gives the emails left 3 seconds; the ones that need more are lost. */
  @PreDestroy
  void stop() throws InterruptedException {
    executor.shutdown();
    if (!executor.awaitTermination(3, TimeUnit.SECONDS)) {
      int unsent = executor.getActiveCount() + executor.shutdownNow().size();
      log.error("Failed to send {} emails: the application is stopping", unsent);
    }
  }

  private void send(UserDto user, EmailType emailType, String subject, String body) {
    try {
      SimpleMailMessage message = new SimpleMailMessage();
      message.setFrom(mailProperties.getFrom());
      message.setTo(user.getEmail());
      message.setSubject(subject);
      message.setText(body);
      mailSender.send(message);
      log.info("Email [{}] sent to user {}", emailType, user.getId());
    } catch (Exception e) {
      logFailure(user, emailType, e);
    }
  }

  /** Without the message of the exception, which can quote the address. */
  private void logFailure(UserDto user, EmailType emailType, Exception e) {
    log.error(
        "Failed to send email [{}] to user {}: {}",
        emailType,
        user.getId(),
        e.getClass().getSimpleName());
  }

  private String subject(EmailType type) {
    return switch (type) {
      case VERIFY_USER   -> "Account Verified";
      case UPDATED_USER  -> "Account Updated";
      case ENABLED_USER  -> "Account Enabled";
      case DISABLED_USER -> "Account Disabled";
      case BANNED_USER   -> "Account Suspended";
      case UNBANNED_USER -> "Account Reinstated";
      case REGISTER_USER, RESET_PASSWORD -> throw needsCode(type);
    };
  }

  private String body(UserDto user, EmailType type) {
    String username = user.getUsername();
    return switch (type) {
      case VERIFY_USER -> String.format(
          "Hello %s,%n%nYour account has been successfully verified.%n%nRegards", username);
      case UPDATED_USER -> String.format(
          "Hello %s,%n%nYour account details have been updated.%n%nRegards", username);
      case ENABLED_USER -> String.format(
          "Hello %s,%n%nYour account has been enabled.%n%nRegards", username);
      case DISABLED_USER -> String.format(
          "Hello %s,%n%nYour account has been disabled. Please contact support.%n%nRegards", username);
      case BANNED_USER -> String.format(
          "Hello %s,%n%nYour account has been suspended. Please contact support.%n%nRegards", username);
      case UNBANNED_USER -> String.format(
          "Hello %s,%n%nYour account suspension has been lifted.%n%nRegards", username);
      case REGISTER_USER, RESET_PASSWORD -> throw needsCode(type);
    };
  }

  private static IllegalArgumentException needsCode(EmailType type) {
    return new IllegalArgumentException(type + " needs a code: use sendCode");
  }
}
