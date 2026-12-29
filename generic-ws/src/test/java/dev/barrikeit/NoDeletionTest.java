package dev.barrikeit;

import static org.assertj.core.api.Assertions.assertThat;

import dev.barrikeit.service.UnverifiedAccountService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.util.ClassUtils;

/** Only generic-rest deletes the accounts that nobody verified, although both share generic-core. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "spring.datasource.url=jdbc:h2:mem:nodeletion;INIT=CREATE SCHEMA IF NOT EXISTS generic",
      "spring.datasource.driverClassName=org.h2.Driver",
      "spring.jpa.database=H2",
      "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
      "spring.jpa.hibernate.ddl-auto=create-drop",
      "logging.file.path=target/logs",
      "server.servlet.context-path=/"
    })
class NoDeletionTest {

  @Autowired ConfigurableListableBeanFactory beans;
  @Autowired ScheduledTaskHolder tasks;

  @Test
  void nothingHereDeletesAccounts() {
    assertThat(ClassUtils.isPresent("dev.barrikeit.service.UnverifiedAccountsTask", null)).isFalse();
    String[] deletion = beans.getBeanNamesForType(UnverifiedAccountService.class);
    assertThat(deletion).hasSize(1);
    assertThat(beans.getDependentBeans(deletion[0]))
        .as("only signing up, which has no address here")
        .containsExactly("userCrudService");
    assertThat(tasks.getScheduledTasks())
        .extracting(Object::toString)
        .isNotEmpty()
        .noneMatch(task -> task.contains("nverified"));
  }
}
