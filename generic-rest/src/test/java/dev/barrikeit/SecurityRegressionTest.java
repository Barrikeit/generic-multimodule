package dev.barrikeit;

import static org.assertj.core.api.Assertions.assertThat;

import dev.barrikeit.core.security.data.entity.BasicUserDetails;
import dev.barrikeit.core.security.util.JwtUtil;
import dev.barrikeit.core.security.util.TokenType;
import dev.barrikeit.core.security.service.UserSessionService;
import dev.barrikeit.core.util.TimeUtil;
import dev.barrikeit.model.domain.Role;
import dev.barrikeit.model.repository.RoleRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** Runs the whole application, on H2, against the faults fixed with core 1.0.1. */
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD) // rate limit
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "spring.datasource.url=jdbc:h2:mem:app;INIT=CREATE SCHEMA IF NOT EXISTS generic",
      "spring.datasource.driverClassName=org.h2.Driver",
      "spring.jpa.database=H2",
      "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
      "spring.jpa.hibernate.ddl-auto=create-drop",
      "spring.flyway.enabled=false",
      "logging.file.path=target/logs",
      "server.servlet.context-path=/"
    })
class SecurityRegressionTest {

  private static final HttpClient CLIENT = HttpClient.newHttpClient();
  private static final String CREDENTIALS = "{\"username\":\"typedname\",\"password\":\"typed!secret\"}";

  @LocalServerPort int port;
  @Autowired JwtUtil jwtUtil;
  @Autowired UserSessionService sessions;

  @Test
  void theLoginLimitCannotBeBypassed() throws Exception {
    for (int i = 0; i < 5; i++) {
      assertThat(login("/%6Cogin", "10.0.0." + i)).isEqualTo(401);
    }
    assertThat(login("/%6Cogin", "10.0.0.8")).isEqualTo(429);
    assertThat(login("/login", "10.0.0.9")).isEqualTo(429);
  }

  @Test
  void codesCannotBeTriedWithoutLimit() throws Exception {
    for (int i = 0; i < 5; i++) {
      assertThat(send("PUT", "/auth/verify?t=AAAABBB" + (i + 2), null).statusCode()).isEqualTo(404);
    }
    assertThat(send("PUT", "/auth/verify?t=AAAABBBB", null).statusCode()).isEqualTo(429);
    assertThat(login("/login", "10.0.0.1")).isEqualTo(429); // the limit is shared
  }

  @Test
  void onlyAnAccessTokenOpensASession() throws Exception {
    BasicUserDetails user =
        new BasicUserDetails(
            UUID.randomUUID(), "someone", "", true, false,
            List.of(new SimpleGrantedAuthority("ADM")), List.of());
    String access = UUID.randomUUID().toString();
    String refresh = UUID.randomUUID().toString();
    var now = TimeUtil.offsetDateTimeNow();
    sessions.createSession(user.getId(), access, refresh, now, now.plusHours(1), TokenType.ACCESS.name());
    sessions.createSession(user.getId(), refresh, access, now, now.plusHours(1), TokenType.REFRESH.name());

    String accessToken = "Bearer " + jwtUtil.generateAccessToken(user, access);
    String refreshToken = "Bearer " + jwtUtil.generateRefreshToken(user, refresh);
    assertThat(send("GET", "/roles", null, "Authorization", accessToken).statusCode()).isEqualTo(200);
    assertThat(send("GET", "/roles", null, "Authorization", refreshToken).statusCode()).isEqualTo(401);
    for (String search : List.of("", "?search=username:a")) {
      assertThat(send("GET", "/users" + search, null, "Authorization", accessToken).statusCode())
          .isEqualTo(200);
    }
    assertThat(send("GET", "/users?search=nonsense", null, "Authorization", accessToken).statusCode())
        .isEqualTo(400);
    assertThat(send("POST", "/auth/check", null, "Authorization", accessToken).body())
        .contains("\"OK\"");
    assertThat(send("POST", "/auth/check", null, "Authorization", refreshToken).body())
        .contains("UNAUTHORIZED");
  }

  @Test
  void aPasswordCannotBeTriedOutsideTheLoginLimit(CapturedOutput output) throws Exception {
    String basic = java.util.Base64.getEncoder().encodeToString("typedname:x".getBytes());
    send("GET", "/roles", null, "Authorization", "Basic " + basic);
    assertThat(output.getAll()).doesNotContain("no encontrado"); // the user was never looked up
  }

  @Test
  void badRequestsHaveTheirOwnStatusAndAreNotLogged(CapturedOutput output) throws Exception {
    assertThat(send("GET", "/roles", null).statusCode()).isEqualTo(401);
    assertThat(send("DELETE", "/auth/login", null).statusCode()).isEqualTo(405);
    assertThat(send("POST", "/auth/login", "{typed").statusCode()).isEqualTo(400);
    assertThat(login("/login", "10.0.0.1")).isEqualTo(401);
    var invalid = send("POST", "/auth/register",
        "{\"username\":\"typed@name\",\"email\":\"a@b.c\",\"password\":\"typedsecret\"}");
    assertThat(invalid.statusCode()).isEqualTo(400);
    assertThat(invalid.body()).doesNotContain("typed");
    assertThat(output.getAll()).doesNotContain("typed", "UnhandledException");
  }

  @Test
  void aBrokenUniqueConstraintIsAConflict() throws Exception {
    assertThat(send("POST", "/public/test-roles", null).statusCode()).isEqualTo(200);
    var duplicate = send("POST", "/public/test-roles", null);
    assertThat(duplicate.statusCode()).isEqualTo(409);
    assertThat(duplicate.body()).doesNotContainIgnoringCase("constraint", "insert");
  }

  @Test
  void errorsAreInTheLanguageOfTheRequest() throws Exception {
    String english = send("POST", "/auth/login", CREDENTIALS, "Accept-Language", "en").body();
    String spanish = send("POST", "/auth/login", CREDENTIALS, "Accept-Language", "es").body();
    assertThat(english).doesNotContain("exception.").isNotEqualTo(spanish);
    assertThat(spanish).doesNotContain("exception.");
  }

  /** No endpoint of the application can break a unique constraint without an earlier check. */
  @TestConfiguration
  static class Duplicates {
    @RestController
    static class RoleWriter {
      @Autowired RoleRepository roles;

      @PostMapping("/public/test-roles")
      void save() {
        Role role = new Role();
        role.setCode("DUP");
        role.setName("Duplicate");
        roles.save(role);
      }
    }
  }

  private int login(String path, String forwardedFor) throws Exception {
    return send("POST", "/auth" + path, CREDENTIALS, "X-Forwarded-For", forwardedFor).statusCode();
  }

  private HttpResponse<String> send(String method, String path, String body, String... headers)
      throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
            .header("app-called-service", "generic-rest")
            .header("Content-Type", "application/json")
            .method(method, HttpRequest.BodyPublishers.ofString(body == null ? "" : body));
    if (headers.length > 0) request.headers(headers);
    return CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }
}
