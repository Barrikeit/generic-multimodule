package dev.barrikeit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;

import dev.barrikeit.core.util.TimeUtil;
import dev.barrikeit.core.util.VerificationCode;
import dev.barrikeit.model.domain.Role;
import dev.barrikeit.model.domain.User;
import dev.barrikeit.model.domain.UserSecurity;
import dev.barrikeit.model.repository.RoleRepository;
import dev.barrikeit.model.repository.UserRepository;
import dev.barrikeit.service.UserCrudService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Reading accounts, changing and resetting passwords, and the codes of the emails, over HTTP. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "spring.datasource.url=jdbc:h2:mem:codes;INIT=CREATE SCHEMA IF NOT EXISTS generic",
      "spring.datasource.driverClassName=org.h2.Driver",
      "spring.jpa.database=H2",
      "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
      "spring.jpa.hibernate.ddl-auto=create-drop",
      "spring.flyway.enabled=false",
      "logging.file.path=target/logs",
      "server.servlet.context-path=/",
      "security.rate-limit.enabled=false",
      "mail.host=localhost" // the sender is a mock: no email leaves the tests
    })
class AccountCodesTest {

  private static final HttpClient CLIENT = HttpClient.newHttpClient();
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String PASSWORD = "Passw0rd#";
  private static final String NEW = "Passw0rd#2";
  private static final Pattern CODE = Pattern.compile("(?m)^[A-HJKMNP-Z2-9]{8}$");

  @LocalServerPort int port;
  @Autowired UserRepository users;
  @Autowired RoleRepository roles;
  @Autowired UserCrudService crud;
  @Autowired JdbcTemplate jdbc;
  @Autowired TransactionTemplate transaction;
  @MockitoBean JavaMailSender mailSender;

  private final BlockingQueue<SimpleMailMessage> sent = new LinkedBlockingQueue<>();

  @BeforeEach
  void data() {
    doAnswer(call -> sent.add(call.getArgument(0)))
        .when(mailSender)
        .send(any(SimpleMailMessage.class));
    user("root", "ADM", security -> security.setEnabled(true));
    user("ana", "USR", security -> security.setEnabled(true));
    user("bob", "USR", security -> security.setEnabled(true));
  }

  @AfterEach
  void clean() {
    transaction.executeWithoutResult(status -> jdbc.update("delete from generic.user_sessions"));
    users.deleteAll();
    roles.deleteAll();
  }

  @Test
  void usersOnlyReadTheirOwnAccount() throws Exception {
    String ana = login("ana", PASSWORD);
    String own = "/users/id/" + id("ana");
    for (String path : List.of("/users/me", "/users/ana", "/users/ANA", own, "/%75sers/me")) {
      var answer = send("GET", path, ana, null);
      assertThat(answer.statusCode()).as(path).isEqualTo(200);
      assertThat(JSON.readTree(answer.body()).at("/content/username").asText()).isEqualTo("ana");
      assertThat(answer.body()).doesNotContain("bcrypt", "noop", "Code", "verification");
    }
    for (String path :
        List.of("", "/", "?page=0", "?search=username:a", "/bob", "/b%6Fb", "/bob/", "/nobody",
            "/id/" + id("bob"), "/%69d/" + id("bob"), "/id/00000000-0000-0000-0000-000000000000",
            "/id/nonsense")) {
      assertThat(send("GET", "/users" + path, ana, null).statusCode()).as(path).isEqualTo(403);
      assertThat(send("GET", "/users" + path, null, null).statusCode()).as(path).isEqualTo(401);
    }
    String root = login("root", PASSWORD);
    assertThat(send("GET", "/users/bob", root, null).statusCode()).isEqualTo(200);
    assertThat(send("GET", "/users/nobody", root, null).statusCode()).isEqualTo(404);
  }

  @Test
  void changingThePasswordEndsTheSessionsAndTheResetCode() throws Exception {
    String code = resetCode();
    String ana = login("ana", PASSWORD);
    String other = login("ana", PASSWORD);
    assertThat(change(ana, "wrong", NEW).body()).contains("current password is not correct");
    assertThat(change(ana, PASSWORD, PASSWORD).body()).contains("must be different");
    for (String invalid : List.of("weak", "Aa#1" + "ñ".repeat(35))) {
      assertThat(change(ana, PASSWORD, invalid).statusCode()).isEqualTo(400);
    }
    assertThat(change(null, PASSWORD, NEW).statusCode()).isEqualTo(401);
    assertThat(change(ana, PASSWORD, NEW).statusCode()).isEqualTo(200);
    for (String token : List.of(ana, other)) {
      assertThat(send("GET", "/users/me", token, null).statusCode()).isEqualTo(401);
    }
    assertThat(reset(code, NEW).statusCode()).isEqualTo(404);
    assertThat(tryLogin("ana", PASSWORD).statusCode()).isEqualTo(401);
    login("ana", NEW);
  }

  @Test
  void aForgottenPasswordIsResetOnceWithTheCode() throws Exception {
    String code = resetCode();
    assertThat(security("ana").getResetCode()).hasSize(64).isNotEqualTo(code);
    String ana = login("ana", PASSWORD);
    tryLogin("ana", "wrong");
    assertThat(reset(code, "weak").statusCode()).isEqualTo(400);
    String typed = " " + code.substring(0, 4).toLowerCase() + "-" + code.substring(4);
    assertThat(reset(typed, NEW).statusCode()).isEqualTo(200);
    assertThat(reset(code, NEW).statusCode()).isEqualTo(404);
    assertThat(security("ana").getLoginAttempts()).isZero();
    assertThat(send("GET", "/users/me", ana, null).statusCode()).isEqualTo(401);
    login("ana", NEW);
  }

  @ParameterizedTest
  @ValueSource(strings = {"ban", "disable", "expiry"})
  void aResetCodeStopsWorking(String reason) throws Exception {
    String code = resetCode();
    switch (reason) {
      case "ban" -> crud.ban(users.findByUsernameEqualsIgnoreCase("ana").orElseThrow().getId(), "x");
      case "disable" -> crud.disable(users.findByUsernameEqualsIgnoreCase("ana").orElseThrow().getId());
      default -> change("ana", s -> s.setResetCodeExpiresAt(TimeUtil.offsetDateTimeNow()));
    }
    assertThat(reset(code, NEW).statusCode()).isEqualTo(404);
    assertThat(reset(null, NEW).statusCode()).isEqualTo(404);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void aResetCodeEndsTheLock(boolean askedBefore) throws Exception {
    String code = askedBefore ? resetCode() : null;
    for (int i = 0; i < 10; i++) tryLogin("ana", "wrong");
    assertThat(security("ana").getLockedUntil()).isNotNull();
    assertThat(tryLogin("ana", PASSWORD).statusCode()).isEqualTo(401);
    if (!askedBefore) code = resetCode();
    assertThat(reset(code, NEW).statusCode()).isEqualTo(200);
    assertThat(security("ana").getLockedUntil()).isNull();
    assertThat(security("ana").getLoginAttempts()).isZero();
    login("ana", NEW);
  }

  /** The answer says nothing, so what tells them apart is the email. */
  @ParameterizedTest
  @CsvSource({
    "/auth/password/forgot, enabled, true",
    "/auth/password/forgot, locked, true",
    "/auth/password/forgot, recent, false",
    "/auth/password/forgot, banned, false",
    "/auth/password/forgot, disabled, false",
    "/auth/password/forgot, waiting, false",
    "/auth/password/forgot, nobody, false",
    "/auth/verify/resend, waiting, true",
    "/auth/verify/resend, recent, false",
    "/auth/verify/resend, enabled, false",
    "/auth/verify/resend, disabled, false",
    "/auth/verify/resend, nobody, false"
  })
  void whoGetsACode(String path, String state, boolean gets) throws Exception {
    user(
        "eva",
        "USR",
        security -> {
          boolean waiting =
              state.equals("waiting") || state.equals("recent") && path.endsWith("resend");
          security.setEnabled(!waiting && !state.equals("disabled"));
          security.setBanned(state.equals("banned"));
          if (state.equals("locked")) {
            security.setLockedUntil(TimeUtil.offsetDateTimeNow().plusMinutes(30));
          }
          // From before the codes expired
          if (waiting) security.setVerificationToken("OLDTOKEN");
          if (state.equals("recent")) {
            security.setResetCodeSentAt(TimeUtil.offsetDateTimeNow().minusSeconds(50));
            security.setVerificationResentAt(TimeUtil.offsetDateTimeNow().minusSeconds(50));
          }
        });
    String email = (state.equals("nobody") ? "nobody" : "EVA") + "@example.com";
    var answer = send("POST", path, null, "{\"email\":\"" + email + "\"}");
    assertThat(answer.statusCode()).isEqualTo(200);
    assertThat(JSON.readTree(answer.body()).at("/message").asText()).startsWith("If the account");
    SimpleMailMessage message = sent.poll(gets ? 5000 : 300, TimeUnit.MILLISECONDS);
    assertThat(message != null).isEqualTo(gets);
    if (gets) {
      assertThat(message.getTo()).containsExactly("eva@example.com");
      assertThat(message.getText()).doesNotContain("http", "/", "{");
      assertThat(answer.body()).doesNotContain(code(message));
    }
  }

  @Test
  void aNewVerificationCodeReplacesTheOldOneAndExpires() throws Exception {
    user("eva", "USR", security -> security.setVerificationToken("AAAABBBB"));
    assertThat(verifyCode("AAAABBBB")).isEqualTo(404); // it has no expiry date
    send("POST", "/auth/verify/resend", null, "{\"email\":\"eva@example.com\"}");
    SimpleMailMessage message = sent.poll(5, TimeUnit.SECONDS);
    assertThat(message.getText()).contains("24 hours");
    var expiry = security("eva").getVerificationExpiresAt();
    change("eva", s -> s.setVerificationExpiresAt(TimeUtil.offsetDateTimeNow()));
    assertThat(verifyCode(code(message))).isEqualTo(404);
    change("eva", s -> s.setVerificationExpiresAt(expiry));
    assertThat(verifyCode(code(message))).isEqualTo(200);
    login("eva", PASSWORD);
  }

  /** The request arrives while the ban is not committed yet: it has to wait and see the ban. */
  @ParameterizedTest
  @ValueSource(strings = {"login", "failed login", "refresh", "verify", "reset", "change"})
  void aBanAtTheSameTimeIsNotLost(String request) throws Exception {
    boolean waiting = request.equals("verify");
    user(
        "eva",
        "USR",
        security -> {
          security.setEnabled(!waiting);
          security.setLoginAttempts(10);
          if (waiting) security.setVerificationToken("AAAABBBB");
          security.setVerificationExpiresAt(TimeUtil.offsetDateTimeNow().plusHours(1));
          security.setResetCode(VerificationCode.hash("CCCCDDDD"));
          security.setResetCodeExpiresAt(TimeUtil.offsetDateTimeNow().plusHours(1));
        });
    JsonNode session =
        waiting ? null : JSON.readTree(tryLogin("eva", PASSWORD).body()).at("/content");
    if (request.equals("failed login")) change("eva", s -> s.setLoginAttempts(10));
    UUID id = UUID.fromString(id("eva"));

    CompletableFuture<Integer> answer = new CompletableFuture<>();
    transaction.executeWithoutResult(
        status -> {
          crud.ban(id, "the reason");
          users.flush();
          answer.completeAsync(
              () -> {
                try {
                  return switch (request) {
                    case "login" -> tryLogin("eva", PASSWORD).statusCode();
                    case "failed login" -> tryLogin("eva", "wrong").statusCode();
                    case "refresh" -> refresh(session);
                    case "verify" -> verifyCode("AAAABBBB");
                    case "reset" -> reset("CCCCDDDD", NEW).statusCode();
                    default -> change(session.at("/token").asText(), PASSWORD, NEW).statusCode();
                  };
                } catch (Exception e) {
                  throw new IllegalStateException(e);
                }
              });
          try {
            Thread.sleep(700); // enough to reach the lock
          } catch (InterruptedException e) {
            throw new IllegalStateException(e);
          }
          assertThat(answer).as("waits for the ban").isNotDone();
        });

    int refused = request.equals("verify") || request.equals("reset") ? 404 : 401;
    assertThat(answer.get(10, TimeUnit.SECONDS)).isEqualTo(refused);
    UserSecurity security = security("eva");
    assertThat(security.isBanned()).isTrue();
    assertThat(security.getBanReason()).isEqualTo("the reason");
    assertThat(security.getResetCode()).isNull();
    assertThat(security.getVerificationToken()).isNull();
    assertThat(
            jdbc.queryForObject(
                "select count(*) from generic.user_sessions where id_user = ?", Integer.class, id))
        .isZero();
  }

  /** Two threads later: the one that looks for the account and the one that sends. */
  @ParameterizedTest
  @ValueSource(strings = {"/auth/password/forgot", "/auth/verify/resend"})
  void theEmailKeepsTheIdOfItsRequest(String path) throws Exception {
    user("eva", "USR", security -> security.setVerificationToken("OLDTOKEN"));
    BlockingQueue<String> ids = new LinkedBlockingQueue<>();
    doAnswer(call -> ids.add("" + MDC.get("correlationId")))
        .when(mailSender)
        .send(any(SimpleMailMessage.class));
    String name = path.endsWith("resend") ? "eva" : "ana";
    var answer = send("POST", path, null, "{\"email\":\"" + name + "@example.com\"}");
    assertThat(ids.poll(5, TimeUnit.SECONDS))
        .isEqualTo(answer.headers().firstValue("X-Correlation-ID").orElseThrow());
  }

  @Test
  void nothingIsSentIfTheTransactionIsUndone() {
    var ana = users.findByUsernameEqualsIgnoreCase("ana").orElseThrow().getId();
    transaction.executeWithoutResult(
        status -> {
          crud.disable(ana);
          status.setRollbackOnly();
        });
    verify(mailSender, after(300).never()).send(any(SimpleMailMessage.class));
    assertThat(security("ana").isEnabled()).isTrue();
  }

  private String resetCode() throws Exception {
    send("POST", "/auth/password/forgot", null, "{\"email\":\"ana@example.com\"}");
    SimpleMailMessage message = sent.poll(5, TimeUnit.SECONDS);
    assertThat(message.getText()).contains("15 minutes", "did not ask");
    return code(message);
  }

  private static String code(SimpleMailMessage message) {
    Matcher code = CODE.matcher(message.getText());
    assertThat(code.find()).isTrue();
    return code.group();
  }

  private HttpResponse<String> change(String token, String current, String changed)
      throws Exception {
    String body =
        JSON.createObjectNode().put("currentPassword", current).put("newPassword", changed).toString();
    return send("PUT", "/users/me/password", token, body);
  }

  private HttpResponse<String> reset(String code, String password) throws Exception {
    String body = JSON.createObjectNode().put("code", code).put("newPassword", password).toString();
    return send("PUT", "/auth/password/reset", null, body);
  }

  private int refresh(JsonNode session) throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/refresh"))
            .header("app-called-service", "generic-rest")
            .header("Authorization", "Bearer " + session.at("/token").asText())
            .header("refresh-token", session.at("/refreshToken").asText())
            .POST(HttpRequest.BodyPublishers.noBody())
            .build();
    return CLIENT.send(request, HttpResponse.BodyHandlers.ofString()).statusCode();
  }

  private int verifyCode(String code) throws Exception {
    return send("PUT", "/auth/verify?t=" + code, null, null).statusCode();
  }

  private UserSecurity security(String username) {
    return users.findByUsernameEqualsIgnoreCase(username).orElseThrow().getSecurity();
  }

  private void change(String username, Consumer<UserSecurity> change) {
    transaction.executeWithoutResult(status -> change.accept(security(username)));
  }

  private String id(String username) {
    return users.findByUsernameEqualsIgnoreCase(username).orElseThrow().getId().toString();
  }

  private void user(String name, String role, Consumer<UserSecurity> state) {
    Role saved =
        roles
            .findByCode(role)
            .orElseGet(
                () -> {
                  Role created = new Role();
                  created.setCode(role);
                  created.setName(role);
                  return roles.save(created);
                });
    User user = new User();
    user.setUsername(name);
    user.setEmail(name + "@example.com");
    user.setPassword("{noop}" + PASSWORD);
    user.getRoles().add(saved);
    UserSecurity security = new UserSecurity();
    security.setOwner(user);
    state.accept(security);
    user.setSecurity(security);
    users.save(user);
  }

  private String login(String username, String password) throws Exception {
    var response = tryLogin(username, password);
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    JsonNode content = JSON.readTree(response.body()).at("/content");
    return content.at("/token").asText();
  }

  private HttpResponse<String> tryLogin(String username, String password) throws Exception {
    String body =
        JSON.createObjectNode().put("username", username).put("password", password).toString();
    return send("POST", "/auth/login", null, body);
  }

  private HttpResponse<String> send(String method, String path, String token, String body)
      throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
            .header("app-called-service", "generic-rest")
            .header("Content-Type", "application/json")
            .header("Accept-Language", "en")
            .method(method, HttpRequest.BodyPublishers.ofString(body == null ? "" : body));
    if (token != null) request.header("Authorization", "Bearer " + token);
    return CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }
}
