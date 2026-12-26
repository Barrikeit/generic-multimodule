package dev.barrikeit;

import static org.assertj.core.api.Assertions.assertThat;

import dev.barrikeit.core.exception.BadRequestException;
import dev.barrikeit.core.exception.NotFoundException;
import dev.barrikeit.core.exception.UnauthorizedException;
import dev.barrikeit.core.security.service.UserSessionService;
import dev.barrikeit.core.security.util.TokenType;
import dev.barrikeit.model.domain.User;
import dev.barrikeit.model.domain.UserSecurity;
import dev.barrikeit.model.repository.UserRepository;
import dev.barrikeit.security.auth.BasicUserDetailsService;
import dev.barrikeit.service.UserCrudService;
import dev.barrikeit.service.UserFilterService;
import dev.barrikeit.service.dto.RoleDto;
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

  @ParameterizedTest
  @CsvSource({
    "disable, false, false, 0",
    "ban, true, true, 0",
    "enable, true, false, 1",
    "unban, true, false, 1"
  })
  void onlyDisablingOrBanningEndsTheSessions(
      String action, boolean enabled, boolean banned, int left) {
    openSession(ana);
    openSession(bob);
    for (int i = 0; i < 2; i++) { // repeating it is not an error
      switch (action) {
        case "disable" -> crud.disable(ana.getId());
        case "ban" -> crud.ban(ana.getId(), "test");
        case "enable" -> crud.enable(ana.getId());
        default -> crud.unban(ana.getId());
      }
    }

    UserSecurity saved = security(ana);
    assertThat(saved.isEnabled()).isEqualTo(enabled);
    assertThat(saved.isBanned()).isEqualTo(banned);
    assertThat(saved.getBanReason()).isEqualTo(banned ? "test" : null);
    assertThat(saved.getBanDate() != null).isEqualTo(banned);
    assertThat(sessions.findUserSessions(ana.getId())).hasSize(left);
    assertThat(sessions.findUserSessions(bob.getId())).hasSize(1);
  }

  @Test
  void aSavedUserStartsDisabledAndCanBeEnabled() {
    UserDto dto =
        UserDto.builder()
            .username("eva")
            .email("eva@example.com")
            .password("x")
            .roles(Set.of())
            .build();
    UUID id = crud.save(dto).getId();
    UserSecurity saved = users.findById(id).orElseThrow().getSecurity();
    assertThat(saved.isEnabled()).isFalse();
    assertThat(saved.getRegistrationDate()).isNotNull();
    assertThat(saved.getVerificationToken()).isNotBlank();

    crud.enable(id);
    saved = users.findById(id).orElseThrow().getSecurity();
    assertThat(saved.isEnabled()).isTrue();
    assertThat(saved.getVerificationToken()).isNull();
  }

  @Test
  void updatingKeepsTheSecurityAndTheSessions() {
    openSession(ana);
    UserDto dto =
        UserDto.builder()
            .username("ana")
            .email("ANA@example.com") // her own
            .name("Ana")
            .roles(Set.of())
            .security(UserSecurityDto.builder().enabled(false).banned(true).build())
            .build();
    assertThat(crud.update(ana.getId(), dto).getName()).isEqualTo("Ana");
    assertThat(security(ana).isEnabled()).isTrue();
    assertThat(security(ana).isBanned()).isFalse();
    assertThat(sessions.findUserSessions(ana.getId())).hasSize(1);

    dto.setEmail("BOB@example.com");
    Assertions.assertThatThrownBy(() -> crud.update(ana.getId(), dto))
        .isInstanceOf(BadRequestException.class);
  }

  @Test
  void anUnknownRoleIsNamedByItsCode() {
    UserDto dto =
        UserDto.builder()
            .username("eva")
            .email("eva@example.com")
            .password("x")
            .roles(Set.of(RoleDto.builder().code("NO").build()))
            .build();
    Assertions.assertThatThrownBy(() -> crud.save(dto))
        .isInstanceOfSatisfying(
            NotFoundException.class, e -> assertThat(e.getMessageArgs()).containsExactly("NO"));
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

  private UserSecurity security(User user) {
    return users.findById(user.getId()).orElseThrow().getSecurity();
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
