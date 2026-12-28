package dev.barrikeit.config.logging;

import dev.barrikeit.core.monitoring.LoggingAspect;
import dev.barrikeit.util.constants.ConfigurationConstants;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Pointcut;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** The packages, and the profiles, in which core logs the start and the end of each method. */
@Aspect
@Component
@Profile({ConfigurationConstants.SPRING_PROFILE_DEVELOPMENT, ConfigurationConstants.SPRING_PROFILE_PRODUCTION})
public class ApplicationLoggingAspect extends LoggingAspect {

  @Override
  @Pointcut(
      "within(dev.barrikeit.model.repository..*)"
          + " || within(dev.barrikeit.service..*)"
          + " || within(dev.barrikeit.rest..*)")
  public void applicationPackages() {}
}
