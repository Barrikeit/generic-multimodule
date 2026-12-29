package dev.barrikeit;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import dev.barrikeit.config.ApplicationProperties;
import dev.barrikeit.config.WebMvcConfiguration;
import dev.barrikeit.service.EmailService;
import dev.barrikeit.service.dto.UserDto;
import dev.barrikeit.util.enums.EmailType;
import java.time.Duration;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.slf4j.MDC;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;

class EmailServiceTest {

  @Test
  void theRegistrationEmailHasTheCodeOnItsOwnLineAndNoLink() throws Exception {
    LocaleContextHolder.setLocale(Locale.ENGLISH);
    BlockingQueue<String> sent = new LinkedBlockingQueue<>();
    JavaMailSenderImpl server =
        new JavaMailSenderImpl() {
          @Override
          public void send(SimpleMailMessage message) {
            sent.add(message.getText());
          }
        };
    ApplicationProperties.MailProperties properties = new ApplicationProperties.MailProperties();
    EmailService emails = new EmailService(server, properties, WebMvcConfiguration.messageSource());
    UserDto user =
        UserDto.builder()
            .id(UUID.randomUUID())
            .username("ana")
            .build();

    emails.sendCode(user, EmailType.REGISTER_USER, "K7MPX4RT", Duration.ofHours(24));
    String text = sent.poll(10, SECONDS);
    assertThat(text.lines()).contains("K7MPX4RT");
    assertThat(text).contains("enter this code", "24 hours").doesNotContain("http", "/", "null");
  }

  /** So that the correlationId of the answer finds the lines of its emails, which another thread writes. */
  @Test
  void anEmailKeepsTheIdOfItsRequest() throws Exception {
    BlockingQueue<String> ids = new LinkedBlockingQueue<>();
    JavaMailSenderImpl server =
        new JavaMailSenderImpl() {
          @Override
          public void send(SimpleMailMessage message) {
            ids.add("" + MDC.get("correlationId"));
          }
        };
    EmailService emails = new EmailService(
            server, new ApplicationProperties.MailProperties(), WebMvcConfiguration.messageSource());
    UserDto user = UserDto.builder().id(UUID.randomUUID()).email("ana@example.com").build();

    for (String id : new String[] {"one", "two", "three"}) {
      MDC.put("correlationId", id);
      try {
        emails.sendEmail(user, EmailType.UPDATED_USER);
      } finally {
        MDC.remove("correlationId");
      }
      assertThat(ids.poll(10, SECONDS)).isEqualTo(id);
    }
    emails.sendEmail(user, EmailType.UPDATED_USER);
    assertThat(ids.poll(10, SECONDS)).isEqualTo("null");
  }

  /** With a mail server that does not answer: two emails being sent, 100 waiting and the rest lost. */
  @Test
  @Timeout(30)
  void waitingEmailsHaveALimitAndNobodyWaitsForThem() throws Exception {
    CountDownLatch answer = new CountDownLatch(1);
    Semaphore trying = new Semaphore(0);
    Semaphore sent = new Semaphore(0);
    JavaMailSenderImpl server =
        new JavaMailSenderImpl() {
          @Override
          public void send(SimpleMailMessage message) {
            trying.release();
            try {
              answer.await();
            } catch (InterruptedException e) {
              throw new IllegalStateException(e);
            }
            sent.release();
          }
        };
    EmailService emails = new EmailService(
            server, new ApplicationProperties.MailProperties(), WebMvcConfiguration.messageSource());
    UserDto user = UserDto.builder().id(UUID.randomUUID()).email("ana@example.com").build();

    for (int i = 0; i < 2; i++) emails.sendEmail(user, EmailType.UPDATED_USER);
    assertThat(trying.tryAcquire(2, 10, SECONDS)).isTrue();
    for (int i = 0; i < 110; i++) emails.sendEmail(user, EmailType.UPDATED_USER);
    assertThat(sent.availablePermits()).isZero();

    answer.countDown();
    assertThat(sent.tryAcquire(102, 10, SECONDS)).isTrue();
    assertThat(sent.tryAcquire(1, SECONDS)).isFalse();
    // It works again once there is room
    emails.sendEmail(user, EmailType.UPDATED_USER);
    assertThat(sent.tryAcquire(10, SECONDS)).isTrue();
  }
}
