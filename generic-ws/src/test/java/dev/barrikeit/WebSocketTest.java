package dev.barrikeit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.barrikeit.core.security.data.entity.BasicUserDetails;
import dev.barrikeit.core.security.service.UserSessionService;
import dev.barrikeit.core.security.util.JwtUtil;
import dev.barrikeit.core.security.util.TokenType;
import java.net.http.WebSocketHandshakeException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/** The application's own settings: origins, topics, heartbeats and the end of the sessions. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "spring.datasource.url=jdbc:h2:mem:ws;INIT=CREATE SCHEMA IF NOT EXISTS generic",
      "spring.datasource.driverClassName=org.h2.Driver",
      "spring.jpa.database=H2",
      "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
      "spring.jpa.hibernate.ddl-auto=create-drop",
      "logging.file.path=target/logs",
      "server.servlet.context-path=/",
      "security.cors.allowed.origins=http://one.test, http://two.test",
      "security.websocket.session-check-interval=200ms"
    })
class WebSocketTest {

  private static final UUID ANA = UUID.randomUUID();

  @LocalServerPort int port;
  @Autowired JwtUtil jwtUtil;
  @Autowired UserSessionService sessions;

  private final List<StompSocket> open = new ArrayList<>();

  @AfterEach
  void close() {
    open.forEach(StompSocket::close);
  }

  @Test
  void onlyTheConfiguredOriginsCanConnect() {
    for (String origin : List.of("http://one.test", "http://two.test", "http://localhost:" + port)) {
      socket(origin);
    }
    assertThatThrownBy(() -> socket("http://other.test"))
        .hasCauseInstanceOf(WebSocketHandshakeException.class);
  }

  @Test
  void theTopicsAndQueuesOfTheApplicationWork() throws Exception {
    StompSocket ana = connect(token());
    ana.send("SUBSCRIBE", "", "id:1", "destination:/topic/hello");
    ana.send("SUBSCRIBE", "", "id:2", "destination:/topic/echo");
    ana.send("SUBSCRIBE", "", "id:3", "destination:/user/queue/pong");
    assertThat(ana.next(300)).isNull(); // nothing refused
    ana.send("SEND", "{\"name\":\"Bob\"}", "destination:/app/hello", "content-type:application/json");
    assertThat(ana.next()).startsWith("MESSAGE").contains("/topic/hello", "Hello Bob");
    ana.send("SEND", "some text", "destination:/app/echo", "content-type:text/plain");
    assertThat(ana.next()).startsWith("MESSAGE").contains("/topic/echo", "some text");
    ana.send("SEND", "", "destination:/app/ping");
    assertThat(ana.next()).startsWith("MESSAGE").contains("/user/queue/pong", "pong");
  }

  @ParameterizedTest
  @CsvSource({"SUBSCRIBE, /topic/users", "SEND, /topic/hello"})
  void otherDestinationsAreRefused(String command, String destination) throws Exception {
    StompSocket ana = connect(token()).send(command, "", "id:1", "destination:" + destination);
    assertThat(ana.next()).startsWith("ERROR").contains("message:ACCESS_DENIED");
    assertThat(ana.next()).startsWith("CLOSED 1002");
  }

  @Test
  void aSocketNeedsALogin() throws Exception {
    StompSocket socket = socket("http://one.test");
    socket.send("STOMP", "", "accept-version:1.2", "app-called-service:generic-ws");
    assertThat(socket.next()).startsWith("ERROR").contains("message:AUTH_FAILED");
  }

  /** Logging out in generic-rest deletes the session from the shared database. */
  @Test
  void aSocketClosesWhenItsSessionEnds() throws Exception {
    String token = token();
    StompSocket ana = connect(token);
    ana.send("SUBSCRIBE", "", "id:1", "destination:/user/queue/errors");
    assertThat(ana.next(300)).isNull();
    sessions.revokeTokenPair(ANA, jwtUtil.extractJti(token));
    assertThat(ana.next()).startsWith("MESSAGE").contains("SESSION_REVOKED");
    assertThat(ana.next()).isEqualTo("CLOSED 4401 SESSION_REVOKED");
  }

  /** The same JSON as with Spring Boot 3: the order, and what comes after it is ignored. */
  @Test
  void theMessagesKeepTheirJson() throws Exception {
    StompSocket ana = connect(token());
    ana.send("SUBSCRIBE", "", "id:1", "destination:/topic/hello");
    assertThat(ana.next(300)).isNull(); // nothing refused
    ana.send("SEND", "{\"name\":\"you\",\"other\":1} more", "destination:/app/hello");
    assertThat(ana.next()).contains("{\"sender\":\"ana\",\"content\":\"Hello you\"}");
  }

  @ParameterizedTest
  @ValueSource(strings = {"CONNECT", "STOMP"})
  void aRevokedTokenCannotConnect(String command) throws Exception {
    String token = token();
    sessions.revokeAll(ANA);
    StompSocket socket = socket("http://one.test");
    socket.send(
        command,
        "",
        "accept-version:1.2",
        "app-called-service:generic-ws",
        "Authorization:Bearer " + token);
    assertThat(socket.next()).startsWith("ERROR").contains("message:SESSION_REVOKED");
    assertThat(socket.next()).startsWith("CLOSED 1002");
  }

  private StompSocket socket(String origin) {
    StompSocket socket = new StompSocket(port, origin);
    open.add(socket);
    return socket;
  }

  private StompSocket connect(String token) throws Exception {
    StompSocket socket = socket("http://one.test");
    socket.send(
        "CONNECT",
        "",
        "accept-version:1.2",
        "heart-beat:10000,10000",
        "app-called-service:generic-ws",
        "Authorization:Bearer " + token);
    assertThat(socket.next()).startsWith("CONNECTED").contains("heart-beat:10000,10000");
    return socket;
  }

  /** An access token with a stored session, as generic-rest would issue it. */
  private String token() {
    BasicUserDetails user =
        new BasicUserDetails(
            ANA, "ana", "", true, false, List.of(new SimpleGrantedAuthority("USR")), List.of());
    String jti = UUID.randomUUID().toString();
    OffsetDateTime now = OffsetDateTime.now();
    sessions.createSession(
        ANA, jti, UUID.randomUUID().toString(), now, now.plusHours(1), TokenType.ACCESS.name());
    return jwtUtil.generateAccessToken(user, jti);
  }
}
