package dev.barrikeit.rest;

import dev.barrikeit.core.web.filter.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.net.URI;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.context.MessageSource;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.support.RequestContextUtils;

/**
 * Application-specific exception handling that takes precedence over the core {@link
 * dev.barrikeit.core.rest.ExceptionController}.
 *
 * <p>This advice only covers what core does not (or handles differently); every other exception
 * falls through to the core handler. It must not extend that handler: it would inherit its catch-all
 * and, having precedence, turn expired logins (401) and forbidden requests (403) into 500. Add app-specific handlers here as needed.
 *
 * <ul>
 *   <li>{@code ErrorResponseException} — the app's {@link
 *       dev.barrikeit.util.exceptions.GenericException} family carries its own status/{@code
 *       ProblemDetail}; without this it would be swallowed by core's catch-all 500 handler.
 *   <li>{@code ConstraintViolationException} — bean validation on {@code @Validated} params (core
 *       only handles {@code MethodArgumentNotValidException}).
 * </ul>
 */
@Slf4j
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice
@RequiredArgsConstructor
public class AppExceptionController {

  private final MessageSource messageSource;

  /** The detail is translated if there is a text for its code. */
  @ExceptionHandler(ErrorResponseException.class)
  public ProblemDetail handleErrorResponse(ErrorResponseException ex, HttpServletRequest req) {
    log.debug("ErrorResponseException: {}", ex.getStatusCode());
    ProblemDetail problem = ex.getBody();
    if (problem.getType() == null) {
      problem.setType(URI.create("about:blank")); // Spring 7 no longer sends it by itself
    }
    String code = ex.getDetailMessageCode();
    String text =
        messageSource.getMessage(
            code, ex.getDetailMessageArguments(), null, RequestContextUtils.getLocale(req));
    // generic-rest's MessageSource answers the code itself when it has no text
    if (text != null && !text.equals(code)) {
      problem.setDetail(text);
    }
    problem.setInstance(URI.create(req.getRequestURI()));
    problem.setProperty("correlationId", MDC.get(CorrelationIdFilter.MDC_KEY));
    return problem;
  }

  @ExceptionHandler(ConstraintViolationException.class)
  public ProblemDetail handleConstraintViolation(
      ConstraintViolationException ex, HttpServletRequest req) {
    log.debug(
        "ConstraintViolationException in: {}",
        ex.getConstraintViolations().stream().map(v -> v.getPropertyPath().toString()).toList());
    ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST);
    problem.setType(URI.create("urn:error:validation"));
    problem.setTitle("Validation failed");
    problem.setInstance(URI.create(req.getRequestURI()));
    problem.setProperty("correlationId", MDC.get(CorrelationIdFilter.MDC_KEY));
    problem.setProperty(
        "errors",
        ex.getConstraintViolations().stream()
            .map(v -> v.getPropertyPath() + ": " + v.getMessage())
            .toList());
    return problem;
  }
}
