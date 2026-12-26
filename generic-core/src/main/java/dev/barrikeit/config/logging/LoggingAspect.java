package dev.barrikeit.config.logging;

import lombok.RequiredArgsConstructor;
import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Pointcut;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;

/**
 * Aspect for tracing method entry and exit on Spring components.
 *
 * <p>Logs method entry and exit at DEBUG level, without arguments or results: they carry what the
 * user typed, passwords and emails included. Does <b>not</b> log exceptions — that responsibility
 * belongs to:
 *
 * <ul>
 *   <li>{@code ExceptionController} for request-thread exceptions
 *   <li>{@code LoggerConfig.installUncaughtExceptionHandler} for rogue threads
 *   <li>The developer explicitly, via {@code Exceptions.logged()}, at the throw site
 * </ul>
 */
@Aspect
@RequiredArgsConstructor
public class LoggingAspect {

  private final Environment env;

  @Pointcut(
      "within(@org.springframework.stereotype.Repository *)"
          + " || within(@org.springframework.stereotype.Service *)"
          + " || within(@org.springframework.web.bind.annotation.RestController *)")
  public void springBeanPointcut() {}

  @Pointcut(
      "within(dev.barrikeit.model.repository..*)"
          + " || within(dev.barrikeit.service..*)"
          + " || within(dev.barrikeit.rest..*)")
  public void applicationPackagePointcut() {}

  private Logger logger(JoinPoint joinPoint) {
    return LoggerFactory.getLogger(joinPoint.getSignature().getDeclaringTypeName());
  }

  @Around("applicationPackagePointcut() && springBeanPointcut()")
  public Object logAround(ProceedingJoinPoint joinPoint) throws Throwable {
    Logger log = logger(joinPoint);
    if (log.isDebugEnabled()) {
      log.debug("Enter: {}()", joinPoint.getSignature().getName());
    }
    try {
      Object result = joinPoint.proceed();
      if (log.isDebugEnabled()) {
        log.debug("Exit: {}()", joinPoint.getSignature().getName());
      }
      return result;
    } catch (Throwable e) {
      if (log.isDebugEnabled()) {
        log.debug(
            "Exit: {}() with exception = {}",
            joinPoint.getSignature().getName(),
            e.getClass().getSimpleName());
      }
      throw e;
    }
  }
}
