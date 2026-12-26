package dev.barrikeit;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import dev.barrikeit.config.ApplicationProperties;
import dev.barrikeit.service.EmailService;
import dev.barrikeit.service.dto.UserDto;
import dev.barrikeit.util.enums.EmailType;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;

class EmailServiceTest {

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
    EmailService emails = new EmailService(server, new ApplicationProperties.MailProperties());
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
