package dev.barrikeit.util.exceptions;

import java.io.Serial;
import java.net.URI;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

@Slf4j
public class GenericException extends ErrorResponseException {
  @Serial private static final long serialVersionUID = 1L;

  /** The message can be a key of i18n/errors_*.properties. */
  public GenericException(HttpStatus status, String message) {
    super(status, ProblemDetail.forStatusAndDetail(status, message), new Throwable(), message, null);
  }

  public GenericException(
      HttpStatus status, URI type, String title, String message, Object... messageArgs) {
    super(status, ProblemDetail.forStatus(status), new Throwable(), message, messageArgs);
    this.setType(type);
    this.setTitle(title);
  }
}
