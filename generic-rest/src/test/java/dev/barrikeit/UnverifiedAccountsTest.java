package dev.barrikeit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import dev.barrikeit.config.ApplicationProperties;
import dev.barrikeit.core.exception.BadRequestException;
import dev.barrikeit.core.exception.NotFoundException;
import dev.barrikeit.model.domain.UserSecurity;
import dev.barrikeit.model.repository.UserRepository;
import dev.barrikeit.service.UnverifiedAccountService;
import dev.barrikeit.service.UnverifiedAccountsTask;
import dev.barrikeit.service.UserCrudService;
import dev.barrikeit.service.dto.RoleDto;
import dev.barrikeit.service.dto.UserDto;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** What deletes accounts: a new sign-up with the same email, and the task. Both cannot be undone. */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "spring.datasource.url=jdbc:h2:mem:unverified;INIT=CREATE SCHEMA IF NOT EXISTS generic",
      "spring.datasource.driverClassName=org.h2.Driver",
      "spring.jpa.database=H2",
      "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
      "spring.jpa.hibernate.ddl-auto=create-drop",
      "spring.flyway.enabled=false",
      "logging.file.path=target/logs",
      "server.servlet.context-path=/",
      "mail.host=localhost", // the sender is a mock: no email leaves the tests
      "security.rate-limit.enabled=false"
    })
class UnverifiedAccountsTest {

  private static final HttpClient CLIENT = HttpClient.newHttpClient();
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String PASSWORD = "Secret#123";
  private static final String OLD_PASSWORD = "Before#123";
  private static final String CODE = "AAAABBBB";

  @LocalServerPort int port;
  @Autowired JdbcTemplate jdbc;
  @Autowired TransactionTemplate transaction; // the pool does not commit by itself
  @Autowired UserRepository repository;
  @Autowired UserCrudService users;
  @Autowired UnverifiedAccountService unverified;
  @Autowired UnverifiedAccountsTask task;
  @MockitoBean JavaMailSender mailSender;

  private final BlockingQueue<SimpleMailMessage> sent = new LinkedBlockingQueue<>();

  @BeforeEach
  void roles() {
    update("insert into generic.roles (id, code, name) values (901, 'ADM', 'Admin')");
    update("insert into generic.roles (id, code, name) values (902, 'USR', 'User')");
    doAnswer(call -> sent.add(call.getArgument(0)))
        .when(mailSender)
        .send(any(SimpleMailMessage.class));
  }

  @AfterEach
  void clean() {
    for (String table :
        List.of("user_sessions", "user_security", "user_roles", "users", "directions",
            "locations", "roles")) {
      update("delete from generic." + table);
    }
  }

  // A new sign-up with the same email

  @Test
  void anExpiredAccountIsReplacedByANewSignUp(CapturedOutput output) throws Exception {
    UUID old = waiting("eva", ago(Duration.ofDays(1).plusMinutes(1)));

    HttpResponse<String> answer = register("eva", "EVA@example.com"); // the same name and email

    assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
    assertThat(exists(old)).isFalse();
    assertThat(verify(CODE)).isEqualTo(404);
    assertThat(login("eva", OLD_PASSWORD)).isEqualTo(401);
    assertThat(login("eva", PASSWORD)).isEqualTo(401); // not verified yet
    assertThat(verify(code(answer))).isEqualTo(200);
    assertThat(login("eva", PASSWORD)).isEqualTo(200);
    assertThat(output.getAll())
        .contains("User " + id("eva") + " replaces the unverified account " + old)
        .doesNotContain("eva@example.com", "EVA@example.com", code(answer));
  }

  @Test
  void theOldUsernameIsFreeAgain() throws Exception {
    waiting("eva", days(2));
    assertThat(register("other", "eva@example.com").statusCode()).isEqualTo(200);
    assertThat(login("eva", OLD_PASSWORD)).isEqualTo(401);
    assertThat(register("eva", "new@example.com").statusCode()).isEqualTo(200);
  }

  @Test
  void anAccountWhoseCodeStillWorksIsNotReplaced() throws Exception {
    UUID old = waiting("eva", ago(Duration.ofDays(1).minusMinutes(1)));
    assertEmailTaken(register("other", "eva@example.com"));
    assertThat(exists(old)).isTrue();
    assertThat(verify(CODE)).isEqualTo(200);
    assertThat(login("eva", OLD_PASSWORD)).isEqualTo(200);
  }

  /** Only the email makes room: a username is taken until its account is deleted. */
  @Test
  void theUsernameOfAnotherExpiredAccountIsStillTaken() throws Exception {
    waiting("eva", days(2));
    waiting("bob", days(2));
    HttpResponse<String> answer = register("bob", "eva@example.com");
    assertThat(answer.statusCode()).isEqualTo(400);
    assertThat(answer.body()).contains("username is already");
    assertThat(exists(id("eva")) && exists(id("bob"))).isTrue();
  }

  @ParameterizedTest
  @ValueSource(strings = {"username", "role", "password", "data"})
  void theOldAccountStaysIfTheNewOneFails(String wrong) {
    UUID old = waiting("eva", days(2));
    waiting("bob", days(2));
    var dto =
        UserDto.builder()
            .username(wrong.equals("username") ? "bob" : wrong.equals("data") ? "x".repeat(51) : "new")
            .email("eva@example.com")
            .password(wrong.equals("password") ? "x".repeat(73) : PASSWORD)
            .roles(Set.of(RoleDto.builder().code(wrong.equals("role") ? "NOT" : "USR").build()))
            .build();
    var error = assertThatThrownBy(() -> users.save(dto));
    switch (wrong) {
      case "role" -> error.isInstanceOf(NotFoundException.class);
      case "data" -> error.hasStackTraceContaining("username");
      default -> error.isInstanceOf(BadRequestException.class);
    }
    assertThat(id("eva")).isEqualTo(old);
    assertThat(rolesOf(old)).isEqualTo(1);
    assertThat(count("user_security")).isEqualTo(2);
    assertThat(verificationToken(old)).isEqualTo(CODE);
  }

  // The task

  @Test
  void anOldUnverifiedAccountIsDeletedWithItsRolesButNotItsDirection(CapturedOutput output) {
    int before = output.getAll().length();
    UUID old = waiting("eva", ago(Duration.ofDays(7).plusMinutes(1)));
    UUID young = waiting("bob", ago(Duration.ofDays(7).minusMinutes(1)));
    update("insert into generic.locations (id, code, country) values (1, 'MAD', 'Spain')");
    UUID direction = UUID.randomUUID();
    update(
        "insert into generic.directions (id, id_location, street, number) values (?, 1, 'A', '1')",
        direction);
    update("update generic.users set id_direction = ? where id = ?", direction, old);

    assertThat(unverified.deleteIfOld(young)).as("not even without the search").isFalse();
    assertThat(task.deleteOld()).isEqualTo(1);

    assertThat(exists(old)).isFalse();
    assertThat(rolesOf(old)).isZero();
    assertThat(exists(young)).isTrue();
    assertThat(rolesOf(young)).isEqualTo(1);
    assertThat(count("user_security")).isEqualTo(1);
    assertThat(count("directions")).isEqualTo(1);
    assertThat(output.getAll().substring(before))
        .contains("Unverified accounts: 1 deleted, 0 failed")
        .doesNotContain("eva", CODE);
  }

  /** Each one is an account to delete but for one thing. */
  @ParameterizedTest
  @CsvSource({
    "enabled, enabled = true",
    "without a code, verification_token = null",
    "banned by the old lockout, banned = true",
    "logged in once, login_date = registration_date",
    "without a registration date, registration_date = null",
    "registered in the future, registration_date = current_timestamp + interval '1' day"
  })
  void anyOtherAccountStays(String kind, String change) throws Exception {
    UUID id = waiting("eva", days(400));
    update("update generic.user_security set " + change + ", verification_expires_at = ?"
        + " where id_user = ?", days(399), id);

    assertThat(task.deleteOld()).as(kind).isZero();
    assertThat(unverified.deleteIfOld(id)).as(kind).isFalse();
    assertEmailTaken(register("other", "eva@example.com"));

    assertThat(exists(id)).isTrue();
    assertThat(rolesOf(id)).isEqualTo(1);
    update("update generic.user_security set enabled = false, verification_token = ?,"
        + " banned = false, login_date = null, registration_date = ? where id_user = ?",
        CODE, days(400), id);
    assertThat(task.deleteOld()).as("without that").isEqualTo(1);
  }

  /** Whatever happens to it afterwards. */
  @ParameterizedTest
  @ValueSource(
      strings = {"verify", "verify disable", "enable", "enable disable", "disable", "ban", "ban unban",
        "ban unban disable"})
  void anAccountThatSomebodyDecidedAboutStays(String actions) throws Exception {
    assertThat(register("eva", "eva@example.com").statusCode()).isEqualTo(200);
    UUID id = id("eva");
    for (String action : actions.split(" ")) {
      switch (action) {
        case "verify" -> assertThat(verify(verificationToken(id))).isEqualTo(200);
        case "enable" -> users.enable(id);
        case "disable" -> users.disable(id);
        case "ban" -> users.ban(id, null);
        default -> users.unban(id);
      }
    }
    update("update generic.user_security set registration_date = ? where id_user = ?", days(400), id);

    assertThat(task.deleteOld()).isZero();
    assertEmailTaken(register("other", "eva@example.com"));
    assertThat(exists(id)).isTrue();
  }

  /** Two batches and some more, with one that fails and others that have to stay among them. */
  @Test
  void oneFailureDoesNotStopTheRest(CapturedOutput output) {
    for (int i = 0; i < 230; i++) waiting("user" + i, days(8));
    for (int i = 0; i < 120; i++) { // a whole batch
      update("update generic.user_security set banned = true where id_user = ?", id("user" + i));
    }
    UUID used = id("user200");
    update("create table generic.orders (id_user uuid references generic.users (id))");
    update("insert into generic.orders values (?)", used);
    try {
      assertThat(task.deleteOld()).isEqualTo(109);
      assertThat(exists(used)).isTrue();
      assertThat(rolesOf(used)).isEqualTo(1);
      assertThat(count("users")).isEqualTo(121);
      assertThat(output.getAll())
          .contains("Unverified accounts: 109 deleted, 1 failed")
          .contains("Failed to delete unverified account " + used)
          .doesNotContain("user200");
    } finally {
      update("drop table generic.orders");
    }
  }

  @Test
  void theDeletionCanBeSwitchedOff(CapturedOutput output) throws Exception {
    var settings = new ApplicationProperties.AccountProperties();
    assertThat(scheduled(settings)).isEqualTo(1);
    assertThat(output.getAll()).contains("registered more than PT168H ago are deleted");
    settings.setDeleteUnverified(false);
    assertThat(scheduled(settings)).isZero();
    assertThat(output.getAll()).contains("Unverified accounts are not deleted");
  }

  private int scheduled(ApplicationProperties.AccountProperties settings) {
    var other = new UnverifiedAccountsTask(unverified, settings);
    other.start();
    var executor =
        (ScheduledThreadPoolExecutor) ReflectionTestUtils.getField(other, "executor");
    int tasks = executor.getQueue().size();
    ReflectionTestUtils.invokeMethod(other, "stop");
    assertThat(executor.isTerminated()).isTrue();
    return tasks;
  }

  /** The dates are compared as moments, whatever their time zone. */
  @Test
  void theTimeZoneDoesNotMatter() {
    UUID old = waiting("eva", ago(Duration.ofDays(7).minusMinutes(1)).withOffsetSameInstant(ZoneOffset.ofHours(-12)));
    assertThat(task.deleteOld()).isZero();
    update("update generic.user_security set registration_date = ? where id_user = ?",
        ago(Duration.ofDays(7).plusMinutes(1)).withOffsetSameInstant(ZoneOffset.ofHours(14)), old);
    assertThat(task.deleteOld()).isEqualTo(1);
  }

  // At the same time

  /** The deletion arrives while the other change is not committed yet: it has to wait and see it. */
  @ParameterizedTest
  @CsvSource({
    "enable, task", "enable, sign-up", "disable, task", "disable, sign-up", "ban, task", "ban, sign-up"
  })
  void aDecisionAtTheSameTimeIsNotLost(String first, String second) throws Exception {
    UUID id = waiting("eva", days(8));
    CompletableFuture<Object> answer =
        whileWaiting(
            () -> {
              switch (first) {
                case "enable" -> users.enable(id);
                case "disable" -> users.disable(id);
                default -> users.ban(id, "the reason");
              }
            },
            () -> second.equals("task") ? task.deleteOld() : status(register("eva2", "eva@example.com")));

    assertThat(answer.get(10, TimeUnit.SECONDS)).isEqualTo(second.equals("task") ? 0 : 400);
    assertThat(exists(id)).isTrue();
    assertThat(verificationToken(id)).isNull();
  }

  /** The other way round: what arrives during the deletion finds nothing. */
  @ParameterizedTest
  @CsvSource({"verify, 404", "login, 401", "sign-up, 200", "enable, 404", "task, 0", "delete, false"})
  void whatArrivesDuringTheDeletionFindsNothing(String request, String expected) throws Exception {
    UUID id = waiting("eva", days(8));
    CompletableFuture<Object> answer =
        whileWaiting(
            () -> assertThat(unverified.deleteIfOld(id)).isTrue(),
            () ->
                switch (request) {
                  case "verify" -> verify(CODE);
                  case "login" -> login("eva", OLD_PASSWORD);
                  case "sign-up" -> status(register("eva", "eva@example.com"));
                  case "task" -> task.deleteOld();
                  case "delete" -> unverified.deleteIfOld(id);
                  default -> {
                    try {
                      yield users.enable(id);
                    } catch (NotFoundException e) {
                      yield 404;
                    }
                  }
                });

    assertThat(answer.get(10, TimeUnit.SECONDS)).hasToString(expected);
    assertThat(exists(id)).isFalse();
    assertThat(count("users")).isEqualTo(request.equals("sign-up") ? 1 : 0);
  }

  @Test
  void twoSignUpsWithTheSameExpiredEmailCreateOneAccount() throws Exception {
    UUID old = waiting("eva", days(2));
    List<CompletableFuture<HttpResponse<String>>> requests =
        IntStream.range(0, 6)
            .mapToObj(i -> CompletableFuture.supplyAsync(() -> register("eva" + i, "eva@example.com")))
            .toList();
    List<HttpResponse<String>> answers = requests.stream().map(CompletableFuture::join).toList();
    assertThat(answers).filteredOn(answer -> answer.statusCode() == 200).hasSize(1);
    for (HttpResponse<String> answer : answers) {
      if (answer.statusCode() != 200) assertEmailTaken(answer);
    }
    assertThat(exists(old)).isFalse();
    assertThat(count("users")).isEqualTo(1);
  }

  /** Neither finds the other before saving: only the unique indexes tell them apart. */
  @ParameterizedTest
  @CsvSource({"other, eva@example.com, email is already", "eva, other@example.com, username is already"})
  void theSecondOfTwoNewSignUpsGetsTheUsualError(String username, String email, String text)
      throws Exception {
    var first =
        UserDto.builder()
            .username("eva")
            .email("eva@example.com")
            .password(PASSWORD)
            .roles(Set.of(RoleDto.builder().code("USR").build()))
            .build();
    CompletableFuture<Object> answer =
        whileWaiting(() -> users.save(first), () -> register(username, email));
    var second = (HttpResponse<?>) answer.get(10, TimeUnit.SECONDS);
    assertThat(second.statusCode()).isEqualTo(400);
    assertThat(second.body().toString()).contains(text);
    assertThat(count("users")).isEqualTo(1);
  }

  /** Runs the second while the first has not been committed, and checks that it waits. */
  private CompletableFuture<Object> whileWaiting(Runnable first, Supplier<Object> second) {
    CompletableFuture<Object> answer = new CompletableFuture<>();
    transaction.executeWithoutResult(
        status -> {
          first.run();
          repository.flush();
          answer.completeAsync(second);
          try {
            Thread.sleep(700); // enough to reach the lock
          } catch (InterruptedException e) {
            throw new IllegalStateException(e);
          }
          assertThat(answer).as("waits").isNotDone();
        });
    return answer;
  }

  // How long a code works, and asking for another

  /** With another code, the 7 days still count from the registration. The email says how long is left. */
  @ParameterizedTest
  @CsvSource({
    "P2D, 24 hours, PT24H",
    "P6D, 23 hours, PT23H", // some milliseconds less than a day
    "P6DT18H30M, 5 hours, PT5H",
    "P6DT22H30M, 1 hour., PT1H",
    "P6DT23H30M, 29 minutes, PT29M",
    "P6DT23H59M30S, , ",
    "P8D, , "
  })
  void aNewCodeNeverOutlivesTheAccount(Duration registeredAgo, String text, Duration left)
      throws Exception {
    UUID id = waiting("eva", ago(registeredAgo));
    assertThat(send("POST", "/auth/verify/resend", "{\"email\":\"eva@example.com\"}").statusCode())
        .isEqualTo(200);

    SimpleMailMessage message = sent.poll(text == null ? 500 : 5000, TimeUnit.MILLISECONDS);
    if (text == null) {
      assertThat(message).isNull();
      assertThat(verificationToken(id)).isEqualTo(CODE);
      return;
    }
    assertThat(message.getText()).contains("lasts " + text);
    String code = verificationToken(id);
    assertThat(message.getText()).contains(code).doesNotContain(CODE);
    assertThat(
            jdbc.queryForObject(
                "select verification_expires_at from generic.user_security", OffsetDateTime.class))
        .isCloseTo(OffsetDateTime.now().plus(left), within(10, ChronoUnit.SECONDS));
    assertEmailTaken(register("other", "eva@example.com"));
    assertThat(verify(code)).isEqualTo(200);
  }

  /** The dates of the code, and none in the accounts from before V1_5. */
  @ParameterizedTest
  @CsvSource({
    "PT1H, , 404", "PT1H, PT1M, 200", "PT1H, -PT1M, 404", "P8D, PT1H, 404", // it can be deleted
    ", PT1M, 200", ", , 404" // without a registration date
  })
  void untilWhenACodeWorks(Duration registeredAgo, Duration expiresIn, int expected) {
    UUID id = waiting("eva", days(0));
    update(
        "update generic.user_security set registration_date = ?, verification_expires_at = ?"
            + " where id_user = ?",
        registeredAgo == null ? null : ago(registeredAgo),
        expiresIn == null ? null : OffsetDateTime.now().plus(expiresIn),
        id);
    assertThat(verify(CODE)).isEqualTo(expected);
    // Either the code works or the email is free, unless the registration date is missing
    assertThat(register("new", "eva@example.com").statusCode())
        .isEqualTo(expected == 200 || registeredAgo == null ? 400 : 200);
  }

  /** Whichever comes first: a new code, and the account stays, or the new account, and no email. */
  @Test
  void aNewCodeAndANewSignUpAtTheSameTime() throws Exception {
    UUID id = waiting("eva", days(2));
    CompletableFuture<Object> answer =
        whileWaiting(
            () -> {
              UserSecurity security = repository.lockSecurity(id).orElseThrow();
              users.setNewVerificationCode(security, users.getNewCodeValidity(security));
            },
            () -> status(register("other", "eva@example.com")));
    assertThat(answer.get(10, TimeUnit.SECONDS)).isEqualTo(400);
    assertThat(verify(verificationToken(id))).isEqualTo(200);

    UUID bob = waiting("bob", days(2));
    transaction.executeWithoutResult(
        status -> {
          assertThat(unverified.deleteIfCodeExpired("bob@example.com")).contains(bob);
          assertThat(send("POST", "/auth/verify/resend", "{\"email\":\"bob@example.com\"}")
                  .statusCode())
              .isEqualTo(200);
          try {
            Thread.sleep(700); // enough to reach the lock
          } catch (InterruptedException e) {
            throw new IllegalStateException(e);
          }
        });
    assertThat(sent.poll(500, TimeUnit.MILLISECONDS)).isNull();
    assertThat(exists(bob)).isFalse();
  }

  /** Registered at that moment, with a code of a day. */
  private UUID waiting(String username, OffsetDateTime registered) {
    UUID id = UUID.randomUUID();
    transaction.executeWithoutResult(
        status -> {
          jdbc.update(
              "insert into generic.users (id, username, email, password) values (?, ?, ?, ?)",
              id, username, username + "@example.com", "{noop}" + OLD_PASSWORD);
          jdbc.update(
              "insert into generic.user_security (id_user, registration_date, verification_token,"
                  + " verification_expires_at, enabled, banned, login_attempts)"
                  + " values (?, ?, ?, ?, false, false, 0)",
              id, registered, CODE, registered.plusDays(1));
          jdbc.update("insert into generic.user_roles (id_user, id_role) values (?, 902)", id);
        });
    return id;
  }

  /** That long ago. */
  private static OffsetDateTime ago(Duration time) {
    return OffsetDateTime.now().minus(time);
  }

  private static OffsetDateTime days(int days) {
    return ago(Duration.ofDays(days));
  }

  private void update(String sql, Object... values) {
    transaction.executeWithoutResult(status -> jdbc.update(sql, values));
  }

  private UUID id(String username) {
    return jdbc.queryForObject(
        "select id from generic.users where username = ?", UUID.class, username);
  }

  private boolean exists(UUID id) {
    return jdbc.queryForObject(
            "select count(*) from generic.users where id = ?", Integer.class, id)
        == 1;
  }

  private int rolesOf(UUID id) {
    return jdbc.queryForObject(
        "select count(*) from generic.user_roles where id_user = ?", Integer.class, id);
  }

  private int count(String table) {
    return jdbc.queryForObject("select count(*) from generic." + table, Integer.class);
  }

  private String verificationToken(UUID id) {
    return jdbc.queryForObject(
        "select verification_token from generic.user_security where id_user = ?", String.class, id);
  }

  private void assertEmailTaken(HttpResponse<String> answer) {
    assertThat(answer.statusCode()).as(answer.body()).isEqualTo(400);
    assertThat(answer.body()).contains("email is already");
  }

  private HttpResponse<String> register(String username, String email) {
    return send(
        "POST",
        "/auth/register",
        "{\"username\":\"%s\",\"email\":\"%s\",\"password\":\"%s\"}"
            .formatted(username, email, PASSWORD));
  }

  private static String code(HttpResponse<String> registered) {
    JsonNode body = JSON.readTree(registered.body());
    return body.path("content").asText();
  }

  private int verify(String code) {
    return send("PUT", "/auth/verify?t=" + code, "").statusCode();
  }

  private int login(String username, String password) {
    return send(
            "POST",
            "/auth/login",
            "{\"username\":\"%s\",\"password\":\"%s\"}".formatted(username, password))
        .statusCode();
  }

  private static int status(HttpResponse<String> answer) {
    return answer.statusCode();
  }

  private HttpResponse<String> send(String method, String path, String body) {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
            .header("app-called-service", "generic-rest")
            .header("Content-Type", "application/json")
            .header("Accept-Language", "en")
            .method(method, HttpRequest.BodyPublishers.ofString(body))
            .build();
    try {
      return CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }
}
