package dev.barrikeit.rest;

import dev.barrikeit.model.domain.Role;
import dev.barrikeit.core.rest.base.GenericCodeController;
import dev.barrikeit.core.rest.Response;
import dev.barrikeit.service.RoleService;
import dev.barrikeit.service.dto.RoleDto;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.support.MessageSourceAccessor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequestMapping("/roles")
public class RoleController extends GenericCodeController<Role, Long, String, RoleDto>
    implements RoleApi {

  private final RoleService service;
  private final MessageSourceAccessor texts;

  public RoleController(RoleService service, MessageSourceAccessor texts) {
    super(service);
    this.service = service;
    this.texts = texts;
  }

  @Override
  @GetMapping(params = {"!page", "!size", "!sort", "!search"})
  public Response<List<RoleDto>> findAll() {
    return Response.error(HttpStatus.FORBIDDEN, texts.getMessage("endpoint.disabled"));
  }

  @Override
  @GetMapping("/id/{id}")
  public Response<RoleDto> findById(@PathVariable("id") Long id) {
    return Response.error(HttpStatus.FORBIDDEN, texts.getMessage("endpoint.disabled"));
  }

  @Override
  @GetMapping("/code/{code}")
  public Response<RoleDto> findByCode(@PathVariable("code") String code) {
    return super.findByCode(code);
  }
}
