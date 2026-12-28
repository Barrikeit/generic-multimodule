package dev.barrikeit.config;

import dev.barrikeit.core.web.JsonHttpMessageConverter;
import dev.barrikeit.core.web.RequestLocaleResolver;
import java.util.List;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.MessageSourceAccessor;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.format.FormatterRegistry;
import org.springframework.format.datetime.standard.DateTimeFormatterRegistrar;
import org.springframework.http.converter.ByteArrayHttpMessageConverter;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.LocaleResolver;
import org.springframework.web.servlet.config.annotation.DelegatingWebMvcConfiguration;
import org.springframework.web.servlet.config.annotation.PathMatchConfigurer;

/**
 * Takes the place of {@code @EnableWebMvc}, which does not let an application change the {@code
 * LocaleResolver}. The methods that override another must call it: the libraries' own settings,
 * such as those of Swagger UI, arrive through it.
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class WebMvcConfiguration extends DelegatingWebMvcConfiguration {

  private final ApplicationProperties.ServerProperties serverProperties;

  @Override
  protected void configurePathMatch(PathMatchConfigurer configurer) {
    super.configurePathMatch(configurer);
    configurer.addPathPrefix(
        serverProperties.getServlet().getApiPath(),
        c -> c.isAnnotationPresent(RestController.class));
  }

  /**
   * Not all of Spring's own, which would also read and write YAML. The order matters: the JSON one
   * accepts everything, and would send the API docs, which are bytes, as a base64 string.
   */
  // The method that replaces it always adds the other converters of Spring
  @SuppressWarnings("removal")
  @Override
  protected void configureMessageConverters(List<HttpMessageConverter<?>> converters) {
    super.configureMessageConverters(converters);
    converters.add(new ByteArrayHttpMessageConverter());
    converters.add(new StringHttpMessageConverter());
    converters.add(new JsonHttpMessageConverter());
  }

  /** LocaleConfiguration */
  @Bean
  @Override
  public LocaleResolver localeResolver() {
    return new RequestLocaleResolver(Locale.ENGLISH, Locale.of("es"));
  }

  /** Static: Spring needs it before there is a servlet context, which the rest of the class uses. */
  @Bean
  public static MessageSource messageSource() {
    ResourceBundleMessageSource messageSource = new ResourceBundleMessageSource();
    messageSource.addBasenames("i18n/messages", "i18n/errors");
    messageSource.setCacheSeconds(300);
    messageSource.setDefaultEncoding("UTF-8");
    messageSource.setDefaultLocale(Locale.ENGLISH);
    messageSource.setUseCodeAsDefaultMessage(true);
    return messageSource;
  }

  /** The texts of {@link #messageSource}, in the language of the request being answered. */
  @Bean
  public MessageSourceAccessor texts(MessageSource messageSource) {
    return new MessageSourceAccessor(messageSource);
  }

  /** DateTimeFormatConfiguration */
  @Override
  protected void addFormatters(FormatterRegistry registry) {
    super.addFormatters(registry);
    DateTimeFormatterRegistrar registrar = new DateTimeFormatterRegistrar();
    registrar.setUseIsoFormat(true);
    registrar.registerFormatters(registry);
  }
}
