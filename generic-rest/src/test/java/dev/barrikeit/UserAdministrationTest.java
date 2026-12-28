package dev.barrikeit;

import static org.assertj.core.api.Assertions.assertThat;

import dev.barrikeit.core.exception.BadRequestException;
import dev.barrikeit.core.exception.NotFoundException;
import dev.barrikeit.core.exception.UnauthorizedException;
import dev.barrikeit.core.security.service.UserSessionService;
import dev.barrikeit.core.security.util.TokenType;
import dev.barrikeit.model.domain.Role;
import dev.barrikeit.model.domain.User;
import dev.barrikeit.model.domain.UserSecurity;
import dev.barrikeit.model.repository.RoleRepository;
import dev.barrikeit.model.repository.UserRepository;
import dev.barrikeit.security.auth.BasicUserDetailsService;
import dev.barrikeit.service.UserCrudService;
import dev.barrikeit.service.UserFilterService;
import dev.barrikeit.service.dto.RoleDto;
import dev.barrikeit.service.dto.UserDto;
import dev.barrikeit.service.dto.UserSecurityDto;
import dev.barrikeit.core.util.VerificationCode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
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
  @Autowired RoleRepository roles;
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
    roles.deleteAll();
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
  void aCodeThatAnotherAccountIsWaitingForIsNotRepeated() {
    try (var codes = Mockito.mockStatic(VerificationCode.class)) {
      codes.when(VerificationCode::random).thenReturn("AAAABBBB", "AAAABBBB", "CCCCDDDD");
      for (String name : List.of("eva", "leo")) {
        crud.save(
            UserDto.builder()
                .username(name)
                .email(name + "@example.com")
                .password("x")
                .roles(Set.of())
                .build());
      }
    }
    assertThat(users.findByVerificationToken("AAAABBBB").orElseThrow().getUsername()).isEqualTo("eva");
    assertThat(users.findByVerificationToken("CCCCDDDD").orElseThrow().getUsername()).isEqualTo("leo");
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
    for (int i = 0; i < 10; i++) {
      Assertions.assertThatThrownBy(() -> logins.authenticate("ana", "wrong"))
          .isInstanceOf(UnauthorizedException.class);
    }
    assertThat(security(ana).getLockedUntil()).isNotNull();
    assertThat(security(ana).isBanned()).isFalse();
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

  @ParameterizedTest
  @ValueSource(strings = {"banned", "enabled"})
  void flagsCanBeSorted(String flag) {
    for (int i = 0; i < 9; i++) user("user" + i, i % 2 == 0, i % 3 == 0);
    for (Sort sort : List.of(Sort.by(flag), Sort.by(flag).descending())) {
      for (String text : new String[] {"", "username:user", "banned:true", "unpaged:true"}) {
        List<Boolean> flags =
            search.search(PageRequest.of(0, 20, sort), text).getContent().stream()
                .map(UserDto::getSecurity)
                .map(flag.equals("banned") ? UserSecurityDto::isBanned : UserSecurityDto::isEnabled)
                .toList();
        assertThat(flags)
            .isNotEmpty()
            .isSortedAccordingTo(
                sort.isSorted() && sort.getOrderFor(flag).isAscending()
                    ? Comparator.naturalOrder()
                    : Comparator.reverseOrder());
      }
      Set<UUID> seen = new HashSet<>();
      for (int page = 0; page < 6; page++) {
        search.search(PageRequest.of(page, 2, sort), "").forEach(user -> seen.add(user.getId()));
      }
      assertThat(seen).hasSize(11); // nobody is repeated or missing
    }
  }

  /** Each user once, by the alphabetically first of its roles. Ana and Bob have none. */
  @ParameterizedTest
  @CsvSource({"true, ''", "false, ''", "true, username:user", "false, username:user",
      "true, roles:USR", "false, roles:USR"})
  void usersWithSeveralRolesAreListedOnce(boolean ascending, String text) {
    Role adm = role("ADM");
    Role usr = role("USR");
    Role wtc = role("WTC");
    List<List<Role>> sets =
        List.of(List.of(usr), List.of(wtc, usr, adm), List.of(wtc), List.of(usr, wtc));
    for (int i = 0; i < 12; i++) {
      User user = user("user" + i, true, false);
      user.getRoles().addAll(sets.get(i % 4));
      users.save(user);
    }
    Sort sort = ascending ? Sort.by("roles") : Sort.by("roles").descending();
    int expected = text.isEmpty() ? 14 : text.startsWith("roles") ? 9 : 12;

    List<UserDto> paged = new ArrayList<>();
    for (int page = 0; page <= expected / 2; page++) {
      var found = search.search(PageRequest.of(page, 2, sort), text);
      assertThat(found.getTotalElements()).isEqualTo(expected);
      paged.addAll(found.getContent());
    }
    String unpaged = text.isEmpty() ? "unpaged:true" : text + ";unpaged:true";
    for (List<UserDto> found :
        List.of(paged, search.search(PageRequest.of(0, 2, sort), unpaged).getContent())) {
      assertThat(found).extracting(UserDto::getId).hasSize(expected).doesNotHaveDuplicates();
      assertThat(
              found.stream()
                  .filter(user -> !user.getRoles().isEmpty())
                  .map(user -> user.getRoles().stream().map(RoleDto::getCode).sorted().toList())
                  .map(codes -> codes.get(0)))
          .isSortedAccordingTo(
              ascending ? Comparator.<String>naturalOrder() : Comparator.reverseOrder());
    }
  }

  /** All the roles that are asked for, with any operator: it has never made a difference for them. */
  @ParameterizedTest
  @CsvSource({
    "roles:USR, user1 user2 user3",
    "roles!USR, user1 user2 user3",
    "roles:USR;roles:ADM, user2 user3",
    "roles:ADM;roles=USR;roles:ADM, user2 user3",
    "roles:ADM;roles:USR;roles:WTC, user3",
    "roles:USR;banned:true;roles:ADM, user3",
    "banned:false;roles:USR;username:user2, user2",
    "roles:USR;roles:NO,",
    "roles:usr,"
  })
  void usersWithAllTheRoles(String text, String names) {
    Role adm = role("ADM");
    Role usr = role("USR");
    Role wtc = role("WTC");
    List<List<Role>> sets =
        List.of(List.of(), List.of(usr), List.of(usr, adm), List.of(usr, adm, wtc), List.of(wtc));
    for (int i = 0; i < sets.size(); i++) {
      User user = user("user" + i, true, i == 3);
      user.getRoles().addAll(sets.get(i));
      users.save(user);
    }
    List<String> expected = names == null ? List.of() : List.of(names.split(" "));
    var found = search.search(PageRequest.of(0, 10, Sort.by("username")), text);
    assertThat(found.getContent()).extracting(UserDto::getUsername).isEqualTo(expected);
    assertThat(found.getTotalElements()).isEqualTo(expected.size());
  }

  /** With a join for each condition, the database needed minutes. */
  @ParameterizedTest
  @ValueSource(strings = {"roles:USR", "banned:false"})
  @Timeout(value = 20, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
  void repeatedConditionsAreNotSlow(String condition) {
    Role usr = role("USR");
    for (int i = 0; i < 20; i++) {
      User user = user("user" + i, true, false);
      user.getRoles().add(usr);
      users.save(user);
    }
    String text = "username:user;" + String.join(";", Collections.nCopies(300, condition));
    assertThat(search.search(PageRequest.of(0, 5), text).getTotalElements()).isEqualTo(20);
  }

  @Test
  void rolesCanBeSortedWithAnotherSortAndSearch() {
    Role adm = role("ADM");
    Role usr = role("USR");
    for (int i = 0; i < 6; i++) {
      User user = user("user" + i, true, i < 4);
      user.getRoles().addAll(i % 2 == 0 ? List.of(usr) : List.of(usr, adm));
      users.save(user);
    }
    Sort sort = Sort.by("roles").and(Sort.by("username").descending());
    for (String text : new String[] {"username:user;banned:true", "banned:true;roles:USR"}) {
      List<String> names = new ArrayList<>();
      for (int page = 0; page < 2; page++) {
        var found = search.search(PageRequest.of(page, 2, sort), text);
        assertThat(found.getTotalPages()).isEqualTo(2);
        assertThat(found.getSort().isSorted()).isTrue(); // the answer says so
        found.forEach(user -> names.add(user.getUsername()));
      }
      assertThat(names).containsExactly("user3", "user1", "user2", "user0");
    }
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

  private Role role(String code) {
    Role role = new Role();
    role.setCode(code);
    role.setName(code);
    return roles.save(role);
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
