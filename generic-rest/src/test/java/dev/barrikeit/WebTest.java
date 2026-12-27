package dev.barrikeit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.Locale;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** Languages, addresses, API docs and health check, over HTTP and on a server in Spanish. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "spring.datasource.url=jdbc:h2:mem:web;INIT=CREATE SCHEMA IF NOT EXISTS generic",
      "spring.datasource.driverClassName=org.h2.Driver",
      "spring.jpa.database=H2",
      "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
      "spring.jpa.hibernate.ddl-auto=create-drop",
      "spring.flyway.enabled=false",
      "logging.file.path=target/logs",
      "server.servlet.context-path=/",
      "security.rate-limit.enabled=false"
    })
class WebTest {

  private static final HttpClient CLIENT = HttpClient.newHttpClient();
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String API = "/api/v1";
  private static final String[] HEADER = {"app-called-service", "generic-rest"};

  @LocalServerPort int port;
  @Autowired JwtUtil jwtUtil;
  @Autowired UserSessionService sessions;
  @MockitoSpyBean DataSource dataSource;

  private final Locale server = Locale.getDefault();

  @BeforeEach
  void aServerInSpanish() {
    Locale.setDefault(Locale.of("es", "ES"));
  }

  @AfterEach
  void restore() {
    Locale.setDefault(server);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      nullValues = "none",
      value = {
        "?language=es|en|es",
        "?language=en|es|en",
        "?language=fr|es|en",
        "?language=@@|es|en",
        "''|es-MX|es",
        "''|fr, es;q=0.5|es",
        "''|fr|en",
        "''|*|en",
        "''|@@|en",
        "''|none|en"
      })
  void theLanguageOfTheTexts(String parameter, String header, String expected) throws Exception {
    boolean spanish = expected.equals("es");
    String[] headers =
        header == null ? HEADER : new String[] {HEADER[0], HEADER[1], "Accept-Language", header};
    String login = API + "/auth/login" + parameter;
    String register = API + "/auth/register" + parameter;
    // core's, the application's, and those of its validations and of Hibernate Validator
    assertThat(send("POST", login, "{\"username\":\"a\",\"password\":\"b\"}", headers).body())
        .contains(spanish ? "Usuario o" : "Incorrect username");
    assertThat(send("POST", API + "/auth/logout" + parameter, "", headers).body())
        .contains(spanish ? "Falta el token" : "The session token is missing");
    assertThat(send("POST", API + "/auth/check" + parameter, "", headers).body())
        .contains(spanish ? "No autorizado" : "Unauthorized");
    assertThat(
            send("POST", register, "{\"username\":\"_\",\"email\":\"a\",\"password\":\"b\"}", headers)
                .body())
        .contains(spanish ? "solo puede contener" : "must contain only")
        .contains(spanish ? "debe ser una" : "must be a well-formed");
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "/roles|Endpoint disabled|Endpoint deshabilitado",
        "/users|Endpoint disabled|Endpoint deshabilitado",
        "/roles/code/NO|Entity not found, NO|No se ha encontrado la entidad, NO",
        "/users/id/00000000-0000-0000-0000-000000000000|Entity not found|No se ha encontrado",
        "/users?search=banned:maybe|banned is not a valid|banned no es un filtro",
        "/users?search=foo:a|foo is not a valid|foo no es un filtro",
        "/users?sort=foo|foo is not a valid|foo no es un criterio",
        "/users?search=nonsense|A parameter of|Un parámetro de"
      })
  void errorsInBothLanguages(String path, String english, String spanish) throws Exception {
    String token = token("ADM");
    String and = path.contains("?") ? "&" : "?";
    assertThat(get(API + path + and + "language=en", token).body()).contains(english);
    assertThat(get(API + path + and + "language=es", token).body()).contains(spanish);
  }

  @ParameterizedTest
  @ValueSource(strings = {"GET", "POST", "PUT", "DELETE", "PATCH"})
  void unknownAddresses(String method) throws Exception {
    String token = "Bearer " + token("ADM");
    for (String path :
        List.of("/", "/nothing", "/version", "/users/ana", "/auth/login", API + "/nothing")) {
      assertThat(send(method, path, "", HEADER).statusCode()).as(path).isEqualTo(401);
      assertThat(
              send(method, path, "", HEADER[0], HEADER[1], "Authorization", token).statusCode())
          .as(path)
          .isEqualTo(404);
    }
  }

  @Test
  void theDocsAreJsonAndHaveTheirOwnPolicy() throws Exception {
    JsonNode docs = JSON.readTree(send("GET", API + "/public/api-docs", "").body());
    assertThat(docs.at("/paths").has(API + "/auth/login")).isTrue();
    assertThat(docs.at("/paths").has(API + "/users/id/{id}/ban")).isTrue();
    assertThat(docs.at("/components/securitySchemes/appHeader/name").asText())
        .isEqualTo("app-called-service");

    var page = send("GET", API + "/public/swagger-ui/index.html", "");
    assertThat(page.statusCode()).isEqualTo(200);
    assertThat(policy(page)).contains("style-src 'self' 'unsafe-inline'");
    assertThat(policy(send("GET", API + "/version", ""))).isEqualTo("default-src 'self'");
    var verify = docs.at("/paths").path(API + "/auth/verify").path("put");
    assertThat(verify.at("/summary").asText()).contains("code of its registration email");
    assertThat(verify.at("/parameters/0/required").asBoolean()).isTrue();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness"})
  void theHealthIsPublicButNotItsDetails(String path) throws Exception {
    var health = send("GET", path, "");
    assertThat(health.statusCode()).isEqualTo(200);
    assertThat(health.body()).contains("\"status\":\"UP\"").doesNotContain("components");
    assertThat(get(path, token("USR")).body()).doesNotContain("components");
  }

  @Test
  void withoutADatabaseItIsDown() throws Exception {
    doThrow(new SQLException("down")).when(dataSource).getConnection();
    var health = send("GET", "/actuator/health", "");
    assertThat(health.statusCode()).isEqualTo(503);
    assertThat(health.body()).doesNotContain("components");
  }

  @Test
  void theRestOfTheActuatorIsForAdministrators() throws Exception {
    assertThat(send("GET", "/actuator/info", "", HEADER).statusCode()).isEqualTo(200);
    for (String path : List.of("/actuator", "/actuator/metrics", "/actuator/health/db")) {
      assertThat(send("GET", path, "", HEADER).statusCode()).as(path).isEqualTo(401);
      assertThat(get(path, token("USR")).statusCode()).as(path).isEqualTo(403);
      assertThat(get(path, token("ADM")).statusCode()).as(path).isEqualTo(200);
    }
    assertThat(get("/actuator/health", token("ADM")).body()).contains("components");
  }

  private static String policy(HttpResponse<String> response) {
    return response.headers().firstValue("Content-Security-Policy").orElse("");
  }

  private HttpResponse<String> get(String path, String token) throws Exception {
    return send("GET", path, "", HEADER[0], HEADER[1], "Authorization", "Bearer " + token);
  }

  private HttpResponse<String> send(String method, String path, String body, String... headers)
      throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json")
            .method(method, HttpRequest.BodyPublishers.ofString(body));
    if (headers.length > 0) request.headers(headers);
    return CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  /** An access token with a stored session. */
  private String token(String role) {
    UUID id = UUID.randomUUID();
    BasicUserDetails user =
        new BasicUserDetails(
            id, "ana", "", true, false, List.of(new SimpleGrantedAuthority(role)), List.of());
    String jti = UUID.randomUUID().toString();
    OffsetDateTime now = OffsetDateTime.now();
    sessions.createSession(
        id, jti, UUID.randomUUID().toString(), now, now.plusHours(1), TokenType.ACCESS.name());
    return jwtUtil.generateAccessToken(user, jti);
  }
}
