package dev.barrikeit.config;

import dev.barrikeit.core.security.config.SecurityProperties;
import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeIn;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.info.Contact;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import java.util.List;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@OpenAPIDefinition(
    info =
        @Info(
            title = "Generic Boot API",
            version = "v1",
            description = "API documentation for Generic Boot services.",
            contact = @Contact(name = "Barrikeit", url = "https://github.com/barrikeit")))
@SecurityScheme(
    name = "bearerAuth",
    type = SecuritySchemeType.HTTP,
    scheme = "bearer",
    bearerFormat = "JWT",
    in = SecuritySchemeIn.HEADER)
public class OpenApiConfig {

  private static final String APP_HEADER = "appHeader";

  /** Lets Swagger UI send the header that AppHeaderValidatorFilter requires. */
  @Bean
  OpenApiCustomizer appHeader(SecurityProperties securityProperties) {
    SecurityProperties.AppValidatorFilterProperties filter =
        securityProperties.getAppValidatorFilter();
    return api -> {
      if (api.getComponents() == null) {
        api.setComponents(new Components());
      }
      api.getComponents()
          .addSecuritySchemes(
              APP_HEADER,
              new io.swagger.v3.oas.models.security.SecurityScheme()
                  .type(io.swagger.v3.oas.models.security.SecurityScheme.Type.APIKEY)
                  .in(io.swagger.v3.oas.models.security.SecurityScheme.In.HEADER)
                  .name(filter.getAppHeaderName())
                  .description("Always " + filter.getAppSelfName()));
      if (api.getPaths() != null) {
        api.getPaths().values().stream()
            .flatMap(path -> path.readOperations().stream())
            .forEach(OpenApiConfig::requireAppHeader);
      }
    };
  }

  /** Together with the token, in the endpoints that need one: both are required. */
  private static void requireAppHeader(Operation operation) {
    if (operation.getSecurity() == null || operation.getSecurity().isEmpty()) {
      operation.setSecurity(List.of(new SecurityRequirement()));
    }
    operation.getSecurity().forEach(requirement -> requirement.addList(APP_HEADER));
  }
}
