package dev.barrikeit.util.constants;

public class ExceptionConstants {
  private ExceptionConstants() {
    throw new IllegalStateException("Constants class");
  }

  // Titulos para los constructores de las excepciones
  public static final String BAD_REQUEST = "The received request has an incorrect format";

  // Los que empiezan por "exception." son claves de i18n/errors_*.properties, en generic-rest
  public static final String INTERNAL_SERVER_ERROR = "Internal Server Error";
  public static final String NOT_FOUND = "Not found Exception";
  public static final String NO_SUCH_MERTHOD = "No method found Exception";
  // Mensages para las nuevas instancias de las Excepciones que extiendan de GenericException()
  public static final String ERROR_INTERNAL_SERVER =
      "An internal error has occurred. Please contact the administrator.";
  public static final String ERROR_NOT_FOUND = "exception.not-found";
  public static final String ERROR_NO_SUCH_MERTHOD = "Method {0} doesn't exist for class {1}";
  public static final String ERROR_PARAMS_VALIDATION = "Invalid parameters";
  public static final String ERROR_FIELD_GET_VALUE =
      "Error al obtener el valor del campo {0} de la clase {1}.";
  public static final String ERROR_FIELD_SET_VALUE =
      "Error al insertar el valor al campo {0} de la clase {1}.";
  public static final String ERROR_MISSING_ANNOTATION =
      "No existe la anotación {0} en la clase {1}";
  public static final String ERROR_INVALID_PARAMETER = "Parámetro {0} no válido.";
  public static final String ERROR_INVALID_PARAMETER_VALUE =
      "Parámetro {0}  con valor {1} no válido.";
  public static final String ERROR_INVALID_SEARCH_OPERATION =
      "{0} es un operador no válido para los parámetros de la búsqueda";
  public static final String ERROR_INVALID_FILTER = "{0} no es un filtro de la búsqueda válido";
  public static final String ERROR_INVALID_SORT = "{0} no es un criterio de ordenación válido";
  // Tokens
  public static final String ERROR_TOKEN_NOT_PRESENT = "";
  public static final String ERROR_TOKEN_INVALID = "";
  public static final String ERROR_TOKEN_EXPIRED = "";
  public static final String ERROR_TOKEN_MISMATCH = "";
  public static final String ERROR_TOKEN_ALREDY_USED = "";
  public static final String EMPTY_COOKIE = "";
  public static final String DESERIALIZED_COOKIE = "";
  // User
  public static final String ERROR_REQUEST_MUST_NOT_BE_NULL = "";
  public static final String ERROR_USER_BANNED = "";
  public static final String ERROR_USER_NOT_ENABLED = "";
  public static final String ERROR_USER_NAME_ALREADY_EXISTS = "exception.user.username-exists";
  public static final String ERROR_USER_EMAIL_ALREADY_EXISTS = "exception.user.email-exists";
  public static final String ERROR_USER_DEACTIVATE_HIMSELF = "exception.user.own-account";
  public static final String ERROR_USER_ALREADY_ENABLED = "exception.user.already-enabled";
  public static final String ERROR_USER_PASSWORD_TOO_LONG = "exception.user.password-too-long";
}
