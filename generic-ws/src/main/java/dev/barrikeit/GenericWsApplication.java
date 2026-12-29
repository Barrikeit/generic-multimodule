package dev.barrikeit;

import dev.barrikeit.config.ApplicationProperties;
import dev.barrikeit.core.web.LoggedApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties({
  ApplicationProperties.GenericProperties.class,
  ApplicationProperties.ServerProperties.class,
  ApplicationProperties.AccountProperties.class,
  ApplicationProperties.MailProperties.class,
})
public class GenericWsApplication extends LoggedApplication {
  public static void main(String[] args) {
    start(GenericWsApplication.class, args);
  }
}
