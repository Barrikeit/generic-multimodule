package dev.barrikeit;

import static org.assertj.core.api.Assertions.assertThat;

import dev.barrikeit.core.exception.BadRequestException;
import dev.barrikeit.core.exception.UnauthorizedException;
import dev.barrikeit.core.security.service.UserSessionService;
import dev.barrikeit.core.security.util.TokenType;
import dev.barrikeit.model.domain.User;
import dev.barrikeit.model.domain.UserSecurity;
import dev.barrikeit.model.repository.UserRepository;
import dev.barrikeit.security.auth.BasicUserDetailsService;
import dev.barrikeit.service.UserCrudService;
import dev.barrikeit.service.UserFilterService;
import dev.barrikeit.service.dto.UserDto;
import dev.barrikeit.service.dto.UserSecurityDto;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** Banning, disabling and searching users. */
@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:users;INIT=CREATE SCHEMA IF NOT EXISTS generic",
      "spring.datasource.driverClassName=org.h2.Driver",
      "spring.jpa.database=H2",
      "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
      "spring.jpa.hibernate.ddl-auto=create-drop",
      "spring.flyway.enabled=false",
      "logging.file.path=target/logs",
      "mail.host=localhost", // nothing listens there: no email leaves the tests
      "mail.port=1"
    })
class UserAdministrationTest {

  @Autowired UserRepository users;
  @Autowired UserCrudService crud;
  @Autowired UserFilterService search;
  @Autowired BasicUserDetailsService logins;
  @Autowired UserSessionService sessions;

  private User ana;
  private User bob;

  @BeforeEach
  void data() {
    SecurityContextHolder.getContext()
        .setAuthentication(new TestingAuthenticationToken("admin", "", "ADM"));
    ana = user("ana", true, false);
    bob = user("bob", false, true);
  }

  @AfterEach
  void clean() {
    SecurityContextHolder.clearContext();
    sessions.revokeAll(ana.getId());
    sessions.revokeAll(bob.getId());
    users.deleteAll();
  }

  // The DTO has the state before the change: toggling inverts `enabled` and copies `banned`

  @ParameterizedTest
  @CsvSource({
    "true, false, 0", // disabled
    "false, true, 0", // enabled but banned
    "false, false, 1" // enabled
  })
  void disablingOrBanningEndsTheSessions(boolean wasEnabled, boolean banned, int left) {
    openSession(ana);
    openSession(bob);
    UserSecurityDto security =
        UserSecurityDto.builder().enabled(wasEnabled).banned(banned).banReason("test").build();
    crud.toggleEnableUser(UserDto.builder().username("ana").security(security).build());

    UserSecurity saved = users.findById(ana.getId()).orElseThrow().getSecurity();
    assertThat(saved.isEnabled()).isEqualTo(!wasEnabled);
    assertThat(saved.isBanned()).isEqualTo(banned);
    assertThat(sessions.findUserSessions(ana.getId())).hasSize(left);
    assertThat(sessions.findUserSessions(bob.getId())).hasSize(1);
  }

  /** Otherwise, anyone who guesses passwords could log the real user out. */
  @Test
  void theLockoutAfterFailedLoginsKeepsTheSessions() {
    openSession(ana);
    for (int i = 0; i < 11; i++) {
      Assertions.assertThatThrownBy(() -> logins.authenticate("ana", "wrong"))
          .isInstanceOf(UnauthorizedException.class);
    }
    assertThat(users.findById(ana.getId()).orElseThrow().getSecurity().isBanned()).isTrue();
    assertThat(sessions.findUserSessions(ana.getId())).hasSize(1);
  }

  @ParameterizedTest
  @CsvSource({
    "banned:true, bob",
    "banned:false, ana",
    "banned=true, bob",
    "banned!true, ana",
    "enabled:true, ana",
    "enabled=false, bob",
    "username:AN, ana",
    "username=ana, ana",
    "username=an,",
    "username=ANA,",
    "enabled:true;banned:true,",
    "enabled:false;banned:true;username:B, bob",
    "banned:false;username=bob,",
    "banned!false;unpaged:true, bob"
  })
  void searches(String text, String found) {
    assertThat(search.search(PageRequest.of(0, 10), text).getContent())
        .extracting(UserDto::getUsername)
        .isEqualTo(found == null ? List.of() : List.of(found));
  }

  @Test
  void flagsWorkWithSortingAndPages() {
    PageRequest second = PageRequest.of(1, 1, Sort.by("username").descending());
    var page = search.search(second, "username:b;banned:true");
    assertThat(page.getTotalElements()).isEqualTo(1);
    assertThat(page.getContent()).isEmpty();
    PageRequest sorted = PageRequest.of(0, 10, Sort.by("username").descending());
    assertThat(search.search(sorted, "email:example;unpaged:true").getContent())
        .extracting(UserDto::getUsername)
        .containsExactly("bob", "ana");
  }

  /** The entities inherit equality from core: by type and id, with a hash that saving keeps. */
  @Test
  void entitiesStayInTheirSetsWhenSaved() {
    assertThat(new UserSecurity()).isNotEqualTo(new UserSecurity());
    User eva = new User();
    eva.setUsername("eva");
    eva.setEmail("eva@example.com");
    eva.setPassword("{noop}right");
    UserSecurity security = new UserSecurity();
    security.setOwner(eva);
    eva.setSecurity(security);
    Set<Object> set = new HashSet<>(List.of(eva, security));
    User saved = users.save(eva);
    assertThat(set).hasSize(2).contains(saved, saved.getSecurity());
    assertThat(users.findById(saved.getId())).contains(saved);
  }

  @ParameterizedTest
  @ValueSource(strings = {"banned:maybe", "enabled=maybe", "banned>true"})
  void invalidSearchesAreTheClientsFault(String text) {
    Assertions.assertThatThrownBy(() -> search.search(PageRequest.of(0, 10), text))
        .isInstanceOf(BadRequestException.class);
  }

  private void openSession(User user) {
    OffsetDateTime now = OffsetDateTime.now();
    String jti = UUID.randomUUID().toString();
    sessions.createSession(
        user.getId(), jti, UUID.randomUUID().toString(), now, now.plusHours(1),
        TokenType.ACCESS.name());
  }

  private User user(String name, boolean enabled, boolean banned) {
    User user = new User();
    user.setUsername(name);
    user.setEmail(name + "@example.com");
    user.setPassword("{noop}right");
    UserSecurity security = new UserSecurity();
    security.setEnabled(enabled);
    security.setBanned(banned);
    security.setOwner(user);
    user.setSecurity(security);
    return users.save(user);
  }
}
