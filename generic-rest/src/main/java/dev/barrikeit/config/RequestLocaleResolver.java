package dev.barrikeit.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpHeaders;
import org.springframework.web.servlet.LocaleResolver;

/**
 * The language of a request: the one in {@code ?language=}, or else in {@code Accept-Language}.
 * English if it is not one of {@link #LANGUAGES}, or not valid. The server's own language never
 * counts, which is why this does not use {@code request.getLocale()}.
 *
 * <p>To add a language, add it here and add its files next to those of {@code i18n/} and {@code
 * ValidationMessages}.
 */
public class RequestLocaleResolver implements LocaleResolver {

  private static final String PARAMETER = "language";
  private static final List<Locale> LANGUAGES = List.of(Locale.ENGLISH, Locale.of("es"));

  @Override
  public Locale resolveLocale(HttpServletRequest request) {
    String language = request.getParameter(PARAMETER);
    if (language == null) {
      language =
          String.join(",", Collections.list(request.getHeaders(HttpHeaders.ACCEPT_LANGUAGE)));
    }
    try {
      Locale found = Locale.lookup(Locale.LanguageRange.parse(language), LANGUAGES);
      return found != null ? found : Locale.ENGLISH;
    } catch (IllegalArgumentException e) {
      return Locale.ENGLISH;
    }
  }

  @Override
  public void setLocale(HttpServletRequest request, HttpServletResponse response, Locale locale) {
    throw new UnsupportedOperationException("The language belongs to each request");
  }
}
