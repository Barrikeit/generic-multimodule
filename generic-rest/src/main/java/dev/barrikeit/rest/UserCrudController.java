package dev.barrikeit.rest;

import dev.barrikeit.model.domain.User;
import dev.barrikeit.core.rest.base.GenericController;
import dev.barrikeit.core.rest.Response;
import dev.barrikeit.service.UserCrudService;
import dev.barrikeit.service.dto.BanDto;
import dev.barrikeit.service.dto.UserDto;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.support.MessageSourceAccessor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequestMapping("/users")
public class UserCrudController extends GenericController<User, UUID, UserDto>
    implements UserCrudApi {

  private final UserCrudService service;
  private final MessageSourceAccessor texts;

  public UserCrudController(UserCrudService service, MessageSourceAccessor texts) {
    super(service);
    this.service = service;
    this.texts = texts;
  }

  @Override
  @GetMapping(params = {"!page", "!size", "!sort", "!search"})
  public Response<List<UserDto>> findAll() {
    return Response.error(HttpStatus.FORBIDDEN, texts.getMessage("endpoint.disabled"));
  }

  @Override
  @GetMapping("/id/{id}")
  public Response<UserDto> findById(@PathVariable("id") UUID id) {
    return Response.ok(service.find(id));
  }

  @Override
  @GetMapping("/{username}")
  public Response<UserDto> findByUsername(@PathVariable("username") String username) {
    return Response.ok(service.findByUsername(username));
  }

  @Override
  @PutMapping("/id/{id}/disable")
  public Response<UserDto> disable(@PathVariable("id") UUID id) {
    return Response.ok(service.disable(id));
  }

  @Override
  @PutMapping("/id/{id}/enable")
  public Response<UserDto> enable(@PathVariable("id") UUID id) {
    return Response.ok(service.enable(id));
  }

  @Override
  @PutMapping("/id/{id}/ban")
  public Response<UserDto> ban(
      @PathVariable("id") UUID id, @RequestBody(required = false) @Valid BanDto ban) {
    return Response.ok(service.ban(id, ban == null ? null : ban.getReason()));
  }

  @Override
  @PutMapping("/id/{id}/unban")
  public Response<UserDto> unban(@PathVariable("id") UUID id) {
    return Response.ok(service.unban(id));
  }
}
