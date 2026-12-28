package dev.barrikeit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;

import dev.barrikeit.core.security.data.entity.BasicUserDetails;
import dev.barrikeit.core.security.service.UserSessionService;
import dev.barrikeit.core.security.util.JwtUtil;
import dev.barrikeit.core.security.util.TokenType;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** The HTTP side of the application: the actuator and what does not exist. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "spring.datasource.url=jdbc:h2:mem:health;INIT=CREATE SCHEMA IF NOT EXISTS generic",
      "spring.datasource.driverClassName=org.h2.Driver",
      "spring.jpa.database=H2",
      "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
      "spring.jpa.hibernate.ddl-auto=create-drop",
      "logging.file.path=target/logs",
      "server.servlet.context-path=/"
    })
class HealthTest {

  private static final HttpClient CLIENT = HttpClient.newHttpClient();

  @LocalServerPort int port;
  @Autowired JwtUtil jwtUtil;
  @Autowired UserSessionService sessions;
  @MockitoSpyBean DataSource dataSource;

  @ParameterizedTest
  @ValueSource(
      strings = {"/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness"})
  void theHealthIsPublicButNotItsDetails(String path) throws Exception {
    for (String token : new String[] {null, token()}) {
      var health = get(path, token);
      assertThat(health.statusCode()).isEqualTo(200);
      assertThat(health.body()).contains("\"status\":\"UP\"").doesNotContain("components");
    }
  }

  /** Nothing here is translated, but clients can send the parameter of generic-rest. */
  @ParameterizedTest
  @ValueSource(
      strings = {
        "/actuator/health?language=es", "/api/v1/version?language=es", "/api/v1/version?language=xx"
      })
  void aLanguageIsNotAnError(String path) throws Exception {
    assertThat(get(path, null).statusCode()).isEqualTo(200);
  }

  @Test
  void withoutADatabaseItIsDown() throws Exception {
    doThrow(new SQLException("down")).when(dataSource).getConnection();
    var health = get("/actuator/health", null);
    assertThat(health.statusCode()).isEqualTo(503);
    assertThat(health.body()).contains("\"status\":\"DOWN\"").doesNotContain("components");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/actuator", "/actuator/info", "/actuator/env", "/actuator/health/db", "/nothing",
        "/api/v1/nothing"
      })
  void theRestIsClosedEvenWithAToken(String path) throws Exception {
    assertThat(get(path, null).statusCode()).isEqualTo(401);
    assertThat(get(path, token()).statusCode()).isEqualTo(401);
  }

  /** What the clients received with Spring Boot 3. */
  @Test
  void theAnswersKeepTheirOrderAndTheirNumericDates() throws Exception {
    assertThat(get("/api/v1/version", null).body())
        .matches(
            "\\{\"status\":\"OK\",\"content\":\\{\"name\":\"[^}]*\\},"
                + "\"timestamp\":\\d+\\.\\d{9},\"requestId\":\"[^\"]+\"\\}");
  }

  /** With Tomcat 11, whoever read the first parameter got an exception, and it was a 500. */
  @ParameterizedTest
  @ValueSource(strings = {"/actuator/health", "/api/v1/version", "/api/v1/version/nothing"})
  void aBadlyEncodedParameterIsABadRequest(String path) throws Exception {
    for (String query : List.of("?x=%FF", "?&&=&")) {
      HttpResponse<String> response = get(path + query, null);
      assertThat(response.statusCode()).as(query).isEqualTo(400);
      assertThat(response.body()).contains("\"type\":\"urn:error:bad-request\"");
    }
    assertThat(get("/nothing?x=%FF", null).statusCode()).isEqualTo(401);
  }

  private HttpResponse<String> get(String path, String token) throws Exception {
    var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
    if (token != null) request.header("Authorization", "Bearer " + token);
    return CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  /** An access token with a stored session, as generic-rest would issue it. */
  private String token() {
    UUID id = UUID.randomUUID();
    BasicUserDetails user =
        new BasicUserDetails(
            id, "ana", "", true, false, List.of(new SimpleGrantedAuthority("USR")), List.of());
    String jti = UUID.randomUUID().toString();
    OffsetDateTime now = OffsetDateTime.now();
    sessions.createSession(
        id, jti, UUID.randomUUID().toString(), now, now.plusHours(1), TokenType.ACCESS.name());
    return jwtUtil.generateAccessToken(user, jti);
  }
}
