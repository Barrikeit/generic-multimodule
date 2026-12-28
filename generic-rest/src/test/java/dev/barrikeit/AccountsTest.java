package dev.barrikeit;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;

import dev.barrikeit.core.security.config.SecurityProperties;
import dev.barrikeit.core.security.data.entity.BasicUserDetails;
import dev.barrikeit.core.security.service.UserSessionService;
import dev.barrikeit.core.security.util.JwtUtil;
import dev.barrikeit.model.domain.Role;
import dev.barrikeit.model.domain.User;
import dev.barrikeit.model.domain.UserSecurity;
import dev.barrikeit.model.repository.RoleRepository;
import dev.barrikeit.model.repository.UserRepository;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Registering, verifying and blocking users, over HTTP. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "spring.datasource.url=jdbc:h2:mem:accounts;INIT=CREATE SCHEMA IF NOT EXISTS generic",
      "spring.datasource.driverClassName=org.h2.Driver",
      "spring.jpa.database=H2",
      "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
      "spring.jpa.hibernate.ddl-auto=create-drop",
      "spring.flyway.enabled=false",
      "logging.file.path=target/logs",
      "server.servlet.context-path=/",
      "security.rate-limit.enabled=false",
      "mail.host=localhost", // nothing listens there: no email leaves the tests
      "mail.port=1"
    })
class AccountsTest {

  private static final HttpClient CLIENT = HttpClient.newHttpClient();
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String PASSWORD = "Passw0rd#";

  @LocalServerPort int port;
  @Autowired UserRepository users;
  @Autowired RoleRepository roles;
  @Autowired JdbcTemplate jdbc;
  @Autowired TransactionTemplate transaction;
  @Autowired JwtUtil jwtUtil;
  @Autowired SecurityProperties security;
  @MockitoSpyBean UserSessionService sessions;

  private String admin;

  @BeforeEach
  void anAdministrator() throws Exception {
    Role adm = role("ADM");
    role("USR");
    User user = new User();
    user.setUsername("root");
    user.setEmail("root@example.com");
    user.setPassword("{noop}" + PASSWORD);
    user.getRoles().add(adm);
    UserSecurity security = new UserSecurity();
    security.setEnabled(true);
    security.setOwner(user);
    user.setSecurity(security);
    users.save(user);
    admin = login("root");
  }

  @AfterEach
  void clean() {
    transaction.executeWithoutResult(status -> jdbc.update("delete from generic.user_sessions"));
    users.deleteAll();
    roles.deleteAll();
  }

  @Test
  void aRegisteredUserLogsInOnceVerified() throws Exception {
    String token = register("ana");
    assertThat(tryLogin("ana").statusCode()).isEqualTo(401);
    assertThat(verify(token).statusCode()).isEqualTo(200);
    String ana = login("ana");
    assertThat(verify(token).statusCode()).isEqualTo(404);

    // The data of a user never include the token, not even for an administrator
    register("bob");
    assertThat(send("GET", "/users/bob", ana, null).statusCode()).isEqualTo(403);
    String bob = send("GET", "/users/bob", admin, null).body();
    assertThat(bob).contains("USR", "security").doesNotContain("verificationToken");
    assertThat(send("GET", "/users?page=0", admin, null).body())
        .contains("bob")
        .doesNotContain("verificationToken");
  }

  /** What a client adds to the body does not reach the account. */
  @Test
  void aRegistrationCannotChooseItsRoleOrSkipTheVerification() throws Exception {
    String body =
        """
        {"username":"mal","email":"mal@example.com","password":"%s","id":"%s","enabled":true,
         "roles":[{"code":"ADM"}],"security":{"enabled":true,"verificationToken":"MNEMNEMN"}}"""
            .formatted(PASSWORD, id("root"));
    assertThat(sendTo(api("/auth/register"), "POST", null, body, "en").statusCode()).isEqualTo(200);
    assertThat(tryLogin("mal").statusCode()).isEqualTo(401);
    assertThat(verify("MNEMNEMN").statusCode()).isEqualTo(404);
    JsonNode user = JSON.readTree(send("GET", "/users/mal", admin, null).body()).at("/content");
    assertThat(user.at("/roles").findValuesAsString("code")).containsExactly("USR");
    assertThat(user.at("/id").asText()).isNotEqualTo(id("root"));
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "ANA|other@example.com|Passw0rd#|en|The username is already in use",
        "ANA|other@example.com|Passw0rd#|es|El nombre de usuario ya está en uso",
        "other|ANA@example.com|Passw0rd#|en|The email is already in use",
        "other|ANA@example.com|Passw0rd#|es|El correo electrónico ya está en uso",
        "other|other@example.com|weak|en|at least 8 characters",
        "other|other@example.com|weak|es|al menos 8 caracteres",
        "a_b|other@example.com|Passw0rd#|en|only letters and digits",
        "a_b|other@example.com|Passw0rd#|es|solo puede contener letras y números"
      })
  void whyARegistrationIsRefused(
      String username, String email, String password, String language, String text)
      throws Exception {
    register("ana");
    var response = tryRegister(username, email, password, language);
    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(response.body()).contains(text);
  }

  @ParameterizedTest
  @CsvSource({"en, size must be", "es, el tamaño debe"})
  void aTooLongUsernameIsTheClientsFault(String language, String text) throws Exception {
    var response = tryRegister("a".repeat(51), "a@example.com", PASSWORD, language);
    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(response.body()).contains(text);
  }

  /** The limit of BCrypt, in bytes: ñ takes two. */
  @Test
  void aPasswordHasAtMost72Bytes() throws Exception {
    String longest = PASSWORD + "a" + "ñ".repeat(31);
    for (String language : new String[] {"en", "es"}) {
      var response = tryRegister("ana", "ana@example.com", longest + "a", language);
      assertThat(response.statusCode()).isEqualTo(400);
      assertThat(response.body()).contains(language.equals("en") ? "The password is too long" : "La contraseña es demasiado larga");
    }
    var response = tryRegister("ana", "ana@example.com", longest, "en");
    assertThat(response.statusCode()).isEqualTo(200);
    verify(JSON.readTree(response.body()).at("/content").asText());
    assertThat(tryLogin("ana", longest).statusCode()).isEqualTo(200);
    // BCrypt alone would accept it. It counts as a wrong password, for the lockout too
    assertThat(tryLogin("ana", longest + "a").statusCode()).isEqualTo(401);
    assertThat(security("ana").at("/loginAttempts").asInt()).isEqualTo(1);
  }

  @Test
  void anAdministratorBlocksAndUnblocks() throws Exception {
    verify(register("ana"));
    for (String[] pair : new String[][] {{"disable", "enable"}, {"ban", "unban"}}) {
      String ana = login("ana");
      var blocked = act(pair[0], id("ana"), admin, null);
      assertThat(blocked.statusCode()).isEqualTo(200);
      assertThat(JSON.readTree(blocked.body()).at("/content/username").asText()).isEqualTo("ana");
      assertThat(send("GET", "/users/ana", ana, null).statusCode()).isEqualTo(401);
      assertThat(tryLogin("ana").statusCode()).isEqualTo(401);
      assertThat(act(pair[1], id("ana"), admin, null).statusCode()).isEqualTo(200);
    }
    login("ana");
  }

  @Test
  void failedLoginsDoNotChangeABan() throws Exception {
    verify(register("ana"));
    tryLogin("ana", "wrong");
    act("ban", id("ana"), admin, reason(3));
    JsonNode ban = security("ana");
    for (int i = 0; i < 12; i++) {
      assertThat(tryLogin("ana", "wrong").statusCode()).isEqualTo(401);
    }
    assertThat(security("ana")).isEqualTo(ban);
    assertThat(ban.at("/loginAttempts").asInt()).isEqualTo(1);
  }

  @ParameterizedTest
  @ValueSource(strings = {"%s%s", " %s - %s ", "-%s%n%s-"})
  void theCodeCanBeTypedInLowerCaseWithSpacesAndHyphens(String typed) throws Exception {
    String code = register("ana");
    assertThat(code).matches("[A-HJKMNP-Z2-9]{8}");
    typed = typed.formatted(code.substring(0, 4), code.substring(4).toLowerCase());
    assertThat(verify(URLEncoder.encode(typed, UTF_8)).statusCode()).isEqualTo(200);
    login("ana");
  }

  /** Tomcat refuses it, and the application never sees the code. */
  @Test
  void aCodeThatIsNotWellEncodedIsABadRequest() throws Exception {
    assertThat(verify("%FF").statusCode()).isEqualTo(400);
  }

  @Test
  void aCodeThatDoesNotWorkGivesTheSameErrorWhateverItIs() throws Exception {
    String used = register("ana");
    verify(used);
    register("bob"); // whose code is not found by any of them
    String wrong = used.equals("AAAABBBB") ? "BBBBAAAA" : "AAAABBBB";
    for (String code :
        new String[] {used, wrong, "", "%20", "%00", "AAAA%00BBBB", "AAAABBB", "AAAABBBB2", "AAAABBB0",
            "%25", "%3Cb%3E", "A".repeat(5000)}) {
      for (String language : new String[] {"en", "es"}) {
        var answer = sendTo(api("/auth/verify?t=" + code), "PUT", null, null, language);
        assertThat(answer.statusCode()).as(code).isEqualTo(404);
        JsonNode problem = JSON.readTree(answer.body());
        assertThat(problem.toString())
            .as(code)
            .contains(
                language.equals("en")
                    ? "The code is not valid, has expired or has already been used"
                    : "El código no es válido, ha caducado o ya se ha usado");
        if (code.length() > 6) assertThat(answer.body()).doesNotContain(code);
      }
    }
    assertThat(tryLogin("bob").statusCode()).isEqualTo(401);
  }

  @Test
  void thereIsNoVerificationPage() throws Exception {
    var answer = send("GET", "/public/verify?t=" + register("ana"), admin, null);
    assertThat(answer.statusCode()).isEqualTo(404);
    assertThat(tryLogin("ana").statusCode()).isEqualTo(401);
  }

  @Test
  void theReasonOfABan() throws Exception {
    verify(register("ana"));
    assertThat(act("ban", id("ana"), admin, reason(256)).statusCode()).isEqualTo(400);
    assertThat(security("ana").at("/banned").asBoolean()).isFalse();
    assertThat(act("ban", id("ana"), admin, reason(255)).statusCode()).isEqualTo(200);
    assertThat(security("ana").at("/banReason").asText()).hasSize(255);
    act("unban", id("ana"), admin, null);
    assertThat(security("ana").at("/banReason").isNull()).isTrue();
    assertThat(security("ana").at("/banDate").isNull()).isTrue();
  }

  @Test
  void theTenthWrongPasswordInARowLocksTheAccount() throws Exception {
    verify(register("ana"));
    fail("ana", 9);
    login("ana"); // they were not in a row
    fail("ana", 9);
    assertThat(security("ana").has("lockedUntil")).isFalse();
    OffsetDateTime before = OffsetDateTime.now();
    fail("ana", 1);
    OffsetDateTime until = lockedUntil("ana");
    assertThat(until).isBetween(before.plusMinutes(29), OffsetDateTime.now().plusMinutes(30));

    JsonNode locked = security("ana");
    assertThat(locked.at("/banned").asBoolean()).isFalse();
    assertThat(locked.at("/banDate").isNull()).isTrue();
    assertThat(locked.at("/lockedUntil").asText())
        .matches("\\d\\d/\\d\\d/\\d{4} \\d\\d:\\d\\d:\\d\\d");
    assertRefusedAsWrong("ana");
    fail("ana", 12);
    assertThat(security("ana")).as("not counted").isEqualTo(locked);
    assertThat(lockedUntil("ana")).as("not longer").isEqualTo(until);
  }

  @Test
  void theLockEndsByItselfAndTheCountStartsAgain() throws Exception {
    verify(register("ana"));
    fail("ana", 10);
    endLock("ana");
    fail("ana", 1);
    assertThat(security("ana").at("/loginAttempts").asInt()).isEqualTo(1);
    fail("ana", 8);
    login("ana");

    fail("ana", 10);
    assertRefusedAsWrong("ana");
    endLock("ana");
    assertThat(security("ana").has("lockedUntil")).isFalse();
    login("ana");
    assertThat(security("ana").at("/loginAttempts").asInt()).isZero();
    assertThat(lockedUntil("ana")).isNull();
  }

  @Test
  void unbanningEndsTheLock() throws Exception {
    verify(register("ana"));
    fail("ana", 10);
    act("enable", id("ana"), admin, null);
    assertRefusedAsWrong("ana"); // enabling is not unbanning
    act("unban", id("ana"), admin, null);
    fail("ana", 1); // not locked again
    login("ana");
  }

  /** With the right password, the answer is that of the ban whether there is a lock or not. */
  @Test
  void theLockNeitherHidesNorLiftsABan() throws Exception {
    verify(register("ana"));
    fail("ana", 10);
    act("ban", id("ana"), admin, reason(3));
    for (int i = 0; i < 2; i++) {
      assertThat(tryLogin("ana").body()).contains("The account is locked");
      assertThat(security("ana").at("/banned").asBoolean()).isTrue();
      endLock("ana");
    }
    act("unban", id("ana"), admin, null);
    login("ana");
  }

  @Test
  void onlyAnAdministratorSeesTheLock() throws Exception {
    verify(register("ana"));
    String ana = login("ana");
    fail("ana", 10);
    for (String own : new String[] {"/users/me", "/users/ana", "/users/id/" + id("ana")}) {
      var answer = send("GET", own, ana, null);
      assertThat(answer.statusCode()).as(own).isEqualTo(200);
      assertThat(answer.body()).contains("security").doesNotContain("lockedUntil");
    }
    for (String path : new String[] {"/users/ana", "/users/id/" + id("ana"), "/users?search=username:ana"}) {
      assertThat(send("GET", path, admin, null).body()).as(path).contains("lockedUntil");
    }
  }

  @Test
  void anOpenSessionIsRenewedDuringTheLockButNotDuringABan() throws Exception {
    verify(register("ana"));
    JsonNode session = JSON.readTree(tryLogin("ana").body()).at("/content");
    fail("ana", 10);
    assertThat(send("GET", "/users/me", session.at("/token").asText(), null).statusCode())
        .isEqualTo(200);
    var renewed = refresh(session);
    assertThat(renewed.statusCode()).as(renewed.body()).isEqualTo(200);
    session = JSON.readTree(renewed.body()).at("/content");
    act("ban", id("ana"), admin, null);
    assertThat(refresh(session).statusCode()).isEqualTo(401);
  }

  @Test
  void simultaneousFailedLoginsLockTheAccountOnce() throws Exception {
    verify(register("ana"));
    for (int expected : new int[] {6, 10, 10}) {
      List<CompletableFuture<Integer>> answers =
          IntStream.range(0, 6)
              .mapToObj(
                  i ->
                      CompletableFuture.supplyAsync(
                          () -> {
                            try {
                              return tryLogin("ana", "wrong").statusCode();
                            } catch (Exception e) {
                              throw new IllegalStateException(e);
                            }
                          },
                          task -> new Thread(task).start()))
              .toList();
      assertThat(answers).extracting(CompletableFuture::join).containsOnly(401);
      assertThat(security("ana").at("/loginAttempts").asInt()).isEqualTo(expected);
      assertThat(lockedUntil("ana") != null).isEqualTo(expected == 10);
    }
  }

  @Test
  void checkingASession() throws Exception {
    JsonNode session = JSON.readTree(tryLogin("root").body()).at("/content");
    String token = session.at("/token").asText();
    var valid = send("POST", "/auth/check", token, null);
    assertThat(valid.statusCode()).isEqualTo(200);
    assertThat(JSON.readTree(valid.body()).at("/content/token").asText()).isEqualTo(token);
    assertThat(JSON.readTree(valid.body()).at("/content/expireAt"))
        .isEqualTo(session.at("/expireAt"));

    assertNoSession(null, "The session token is missing");
    assertNoSession("nonsense", "The session is not valid");
    assertNoSession("a.b.c", "The session is not valid");
    assertNoSession(token + "x", "The session is not valid");
    assertNoSession(session.at("/refreshToken").asText(), "The session is not valid");
    assertNoSession(expired(token), "The session has expired");
    send("POST", "/auth/logout", token, null);
    assertNoSession(token, "The session is not valid");
  }

  private void assertNoSession(String token, String detail) throws Exception {
    var answer = send("POST", "/auth/check", token, null);
    assertThat(answer.statusCode()).as(token).isEqualTo(401);
    JsonNode problem = JSON.readTree(answer.body());
    assertThat(problem.at("/type").asText()).isEqualTo("urn:error:unauthorized");
    assertThat(problem.at("/detail").asText()).isEqualTo(detail);
  }

  @Test
  void aFailureOfTheDatabaseIsNotAnInvalidSession() throws Exception {
    var failure = new DataAccessResourceFailureException("test");
    doThrow(failure).when(sessions).validateToken(any(), any()); // the filter reads it first
    assertThat(send("POST", "/auth/check", admin, null).statusCode()).isEqualTo(500);
    doReturn(true).doThrow(failure).when(sessions).validateToken(any(), any());
    assertThat(send("POST", "/auth/check", admin, null).statusCode()).isEqualTo(500);
  }

  @Test
  void aSessionThatCannotBeSavedUndoesTheLogin() throws Exception {
    verify(register("ana"));
    String ana = login("ana");
    tryLogin("ana", "wrong");
    doThrow(new IllegalStateException("test"))
        .when(sessions)
        .createSession(any(), any(), any(), any(), any(), eq("REFRESH"));

    assertThat(tryLogin("ana").statusCode()).isEqualTo(500);

    assertThat(security("ana").at("/loginAttempts").asInt()).isEqualTo(1);
    assertThat(sessions.findUserSessions(UUID.fromString(id("ana")))).hasSize(2);
    assertThat(send("GET", "/users/me", ana, null).statusCode()).isEqualTo(200);
  }

  @ParameterizedTest
  @ValueSource(strings = {"disable", "ban", "enable"})
  void anOldVerificationCodeIsNoWayBack(String action) throws Exception {
    String token = register("ana");
    act(action, id("ana"), admin, null);
    act("disable", id("ana"), admin, null);
    act("unban", id("ana"), admin, null);
    assertThat(verify(token).statusCode()).isEqualTo(404);
    assertThat(tryLogin("ana").statusCode()).isEqualTo(401);
  }

  @ParameterizedTest
  @ValueSource(strings = {"disable", "ban"})
  void administratorsCannotBlockThemselves(String action) throws Exception {
    var response = act(action, id("root"), admin, null);
    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(response.body()).contains("your own account");
    assertThat(security("root").at("/enabled").asBoolean()).isTrue();
    assertThat(security("root").at("/banned").asBoolean()).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"disable", "enable", "ban", "unban"})
  void onlyAdministratorsCan(String action) throws Exception {
    verify(register("ana"));
    String ana = login("ana");
    String target = id("root");
    assertThat(act(action, target, null, null).statusCode()).isEqualTo(401);
    assertThat(act(action, target, ana, null).statusCode()).isEqualTo(403);
    assertThat(act("ban", target, ana, reason(256)).statusCode()).isEqualTo(403);
    assertThat(act(action + "/", target, ana, null).statusCode()).isEqualTo(403);
    String encoded = "http://localhost:" + port + "/api/v1/%75sers/id/" + target + "/" + action;
    assertThat(sendTo(encoded, "PUT", ana, null, "en").statusCode()).isEqualTo(403);
    // Without the API path there is nothing, for administrators either
    for (String users : new String[] {"/users", "/%75sers"}) {
      String path = "http://localhost:" + port + users + "/id/" + target + "/" + action;
      for (String token : new String[] {ana, admin}) {
        assertThat(sendTo(path, "PUT", token, null, "en").statusCode()).as(path).isEqualTo(404);
      }
    }
    login("root");
    var unknown = act(action, UUID.randomUUID().toString(), admin, null);
    assertThat(unknown.statusCode()).isEqualTo(404);
    assertThat(unknown.body()).contains("Entity not found");
  }

  private Role role(String code) {
    Role role = new Role();
    role.setCode(code);
    role.setName(code);
    return roles.save(role);
  }

  private String id(String username) {
    return users.findByUsernameEqualsIgnoreCase(username).orElseThrow().getId().toString();
  }

  private JsonNode security(String username) throws Exception {
    return JSON.readTree(send("GET", "/users/" + username, admin, null).body())
        .at("/content/security");
  }

  /** Wrong passwords. */
  private void fail(String username, int times) throws Exception {
    for (int i = 0; i < times; i++) {
      assertThat(tryLogin(username, "wrong").statusCode()).isEqualTo(401);
    }
  }

  private void assertRefusedAsWrong(String username) throws Exception {
    var right = tryLogin(username);
    assertThat(right.statusCode()).isEqualTo(401);
    assertThat(right.body()).contains("Incorrect username or password");
    String id = "\"correlationId\":\"[^\"]*\"";
    assertThat(right.body().replaceAll(id, ""))
        .isEqualTo(tryLogin(username, "wrong").body().replaceAll(id, ""));
  }

  private OffsetDateTime lockedUntil(String username) {
    return users.findByUsernameEqualsIgnoreCase(username).orElseThrow().getSecurity().getLockedUntil();
  }

  /** As if the time of the lock had passed. */
  private void endLock(String username) {
    transaction.executeWithoutResult(
        status ->
            users
                .findByUsernameEqualsIgnoreCase(username)
                .orElseThrow()
                .getSecurity()
                .setLockedUntil(OffsetDateTime.now().minusSeconds(1)));
  }

  /** The same access token, but expired. */
  private String expired(String token) {
    SecurityProperties settings = new SecurityProperties();
    settings.setJwt(new SecurityProperties.JwtProperties());
    settings.getJwt().setSecret(security.getJwt().getSecret());
    settings.getJwt().setIssuer(security.getJwt().getIssuer());
    settings.getJwt().setExpiration(-1);
    BasicUserDetails user =
        new BasicUserDetails(
            jwtUtil.extractUserId(token), "x", "", true, false, List.of(), List.of());
    return new JwtUtil(settings).generateAccessToken(user, jwtUtil.extractJti(token));
  }

  private HttpResponse<String> refresh(JsonNode session) throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create(api("/auth/refresh")))
            .header("app-called-service", "generic-rest")
            .header("Authorization", "Bearer " + session.at("/token").asText())
            .header("refresh-token", session.at("/refreshToken").asText())
            .POST(HttpRequest.BodyPublishers.noBody())
            .build();
    return CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
  }

  private static String reason(int length) {
    return "{\"reason\":\"" + "x".repeat(length) + "\"}";
  }

  private HttpResponse<String> act(String action, String id, String token, String body)
      throws Exception {
    return send("PUT", "/users/id/" + id + "/" + action, token, body);
  }

  private String register(String username) throws Exception {
    var response = tryRegister(username, username + "@example.com", PASSWORD, "en");
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    return JSON.readTree(response.body()).at("/content").asText();
  }

  private HttpResponse<String> tryRegister(
      String username, String email, String password, String language) throws Exception {
    String body =
        JSON.createObjectNode()
            .put("username", username)
            .put("email", email)
            .put("password", password)
            .toString();
    return sendTo(api("/auth/register"), "POST", null, body, language);
  }

  private HttpResponse<String> verify(String token) throws Exception {
    return send("PUT", "/auth/verify?t=" + token, null, null);
  }

  private String login(String username) throws Exception {
    var response = tryLogin(username);
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    return JSON.readTree(response.body()).at("/content/token").asText();
  }

  private HttpResponse<String> tryLogin(String username) throws Exception {
    return tryLogin(username, PASSWORD);
  }

  private HttpResponse<String> tryLogin(String username, String password) throws Exception {
    String body =
        JSON.createObjectNode().put("username", username).put("password", password).toString();
    return send("POST", "/auth/login", null, body);
  }

  private HttpResponse<String> send(String method, String path, String token, String body)
      throws Exception {
    return sendTo(api(path), method, token, body, "en");
  }

  private String api(String path) {
    return "http://localhost:" + port + "/api/v1" + path;
  }

  private static HttpResponse<String> sendTo(
      String uri, String method, String token, String body, String language) throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create(uri))
            .header("app-called-service", "generic-rest")
            .header("Content-Type", "application/json")
            .header("Accept-Language", language)
            .method(method, HttpRequest.BodyPublishers.ofString(body == null ? "" : body));
    if (token != null) request.header("Authorization", "Bearer " + token);
    return CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }
}
