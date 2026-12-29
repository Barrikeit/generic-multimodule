package dev.barrikeit;

import static org.assertj.core.api.Assertions.assertThat;

import dev.barrikeit.model.domain.Direction;
import dev.barrikeit.model.domain.Location;
import dev.barrikeit.model.domain.Module;
import dev.barrikeit.model.domain.Role;
import dev.barrikeit.model.domain.User;
import dev.barrikeit.model.domain.UserSecurity;
import dev.barrikeit.service.UserCrudService;
import dev.barrikeit.service.UserFilterService;
import dev.barrikeit.service.dto.RoleDto;
import dev.barrikeit.service.dto.UserDto;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.transaction.support.TransactionTemplate;

/** How many queries it takes to read users, which must not depend on how many users there are. */
@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:queries;INIT=CREATE SCHEMA IF NOT EXISTS generic",
      "spring.datasource.driverClassName=org.h2.Driver",
      "spring.jpa.database=H2",
      "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
      "spring.jpa.hibernate.ddl-auto=create-drop",
      "spring.jpa.properties.hibernate.generate_statistics=true",
      "spring.flyway.enabled=false",
      "logging.file.path=target/logs",
      "mail.host=localhost", // nothing listens there: no email leaves the tests
      "mail.port=1"
    })
class UserListQueriesTest {

  private static final int USERS = 60;

  @Autowired UserFilterService search;
  @Autowired UserCrudService crud;
  @Autowired EntityManager entities;
  @Autowired EntityManagerFactory factory;
  @Autowired TransactionTemplate transaction;

  private Statistics statistics;

  /** One in three has no roles, one in three has two, given last first, and one in two a direction. */
  @BeforeEach
  void createUsers() {
    transaction.executeWithoutResult(
        status -> {
          Module module = Module.builder().code("ALL").name("All").build();
          entities.persist(module);
          List<Role> roles = new ArrayList<>();
          for (String code : List.of("ADM", "USR")) {
            Role role = new Role();
            role.setCode(code);
            role.setName(code);
            role.getModules().add(module);
            entities.persist(role);
            roles.add(role);
          }
          for (int i = 0; i < USERS; i++) {
            User user = new User();
            user.setUsername("user%02d".formatted(i));
            user.setEmail(user.getUsername() + "@example.com");
            user.setPassword("{noop}x");
            List<Role> given = new ArrayList<>(roles.subList(0, i % 3));
            Collections.reverse(given);
            user.getRoles().addAll(given);
            if (i % 2 == 0) {
              user.setDirection(direction(i));
            }
            UserSecurity security = new UserSecurity();
            security.setEnabled(i % 5 != 0);
            security.setOwner(user);
            user.setSecurity(security);
            entities.persist(user);
          }
        });
    statistics = factory.unwrap(SessionFactory.class).getStatistics();
    statistics.clear();
  }

  @AfterEach
  void deleteUsers() {
    transaction.executeWithoutResult(
        status -> {
          for (Class<?> type :
              List.of(User.class, Direction.class, Location.class, Role.class, Module.class)) {
            entities
                .createQuery("from " + type.getName(), type)
                .getResultList()
                .forEach(entities::remove);
          }
        });
  }

  /** The users, their number, and one query for each of security, roles, directions and locations. */
  @ParameterizedTest
  @CsvSource({
    "3, ''",
    "20, ''",
    "50, ''",
    "20, enabled:true",
    "20, roles:ADM",
    "1, unpaged:true",
    "1, enabled:true;unpaged:true"
  })
  void aListTakesTheSameQueriesWhateverItsSize(int size, String text) {
    Page<UserDto> page = search.search(PageRequest.of(0, size, Sort.by("username")), text);

    assertThat(statistics.getPrepareStatementCount()).isLessThanOrEqualTo(6);
    List<Integer> expected = new ArrayList<>();
    for (int i = 0; i < USERS; i++) {
      if ((!text.contains("enabled") || i % 5 != 0) && (!text.contains("roles") || i % 3 != 0)) {
        expected.add(i);
      }
    }
    assertThat(page.getTotalElements()).isEqualTo(expected.size());
    assertThat(page.getContent())
        .hasSize(text.contains("unpaged") ? expected.size() : size)
        .allSatisfy(
            user -> {
              int i = Integer.parseInt(user.getUsername().substring(4));
              assertThat(user.getRoles())
                  .extracting(RoleDto::getCode)
                  .containsExactlyElementsOf(List.of("ADM", "USR").subList(0, i % 3));
              assertThat(user.getSecurity().isEnabled()).isEqualTo(i % 5 != 0);
              if (i % 2 == 0) {
                assertThat(user.getDirection().getStreet()).isEqualTo("Street " + i);
                assertThat(user.getDirection().getLocation().getCode()).isEqualTo("L" + i);
              } else {
                assertThat(user.getDirection()).isNull();
              }
            });
  }

  /** Without a transaction, Hibernate would open another session, and connection, for each relation. */
  @Test
  void aUserIsReadByNameInASingleSession() {
    assertThat(crud.findByUsername("USER02").getRoles())
        .extracting(RoleDto::getCode)
        .containsExactly("ADM", "USR"); // like in the list
    assertThat(statistics.getSessionOpenCount()).isEqualTo(1);
  }

  private Direction direction(int i) {
    Location location = Location.builder().code("L" + i).country("Country").build();
    entities.persist(location);
    Direction direction =
        Direction.builder().location(location).street("Street " + i).number("1").build();
    entities.persist(direction);
    return direction;
  }
}
