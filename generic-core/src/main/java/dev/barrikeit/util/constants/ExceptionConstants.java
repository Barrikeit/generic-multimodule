package dev.barrikeit.util.constants;

/** Claves de los textos de error, que están en i18n/errors_*.properties, en generic-rest. */
public class ExceptionConstants {
  private ExceptionConstants() {
    throw new IllegalStateException("Constants class");
  }

  public static final String ERROR_NOT_FOUND = "exception.not-found";
  /** Su texto es el de core. */
  public static final String ERROR_INVALID_FILTER = "exception.search.invalid-filter";
  // Tokens
  public static final String ERROR_TOKEN_NOT_PRESENT = "exception.auth.token-missing";
  // User
  public static final String ERROR_USER_NAME_ALREADY_EXISTS = "exception.user.username-exists";
  public static final String ERROR_USER_EMAIL_ALREADY_EXISTS = "exception.user.email-exists";
  public static final String ERROR_USER_DEACTIVATE_HIMSELF = "exception.user.own-account";
  public static final String ERROR_USER_INVALID_CODE = "exception.user.invalid-code";
  public static final String ERROR_USER_PASSWORD_TOO_LONG = "exception.user.password-too-long";
  public static final String ERROR_USER_WRONG_PASSWORD = "exception.user.wrong-password";
  public static final String ERROR_USER_SAME_PASSWORD = "exception.user.same-password";
}
