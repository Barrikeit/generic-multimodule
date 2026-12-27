package dev.barrikeit.service;

import lombok.extern.slf4j.Slf4j;
import dev.barrikeit.model.domain.Role;
import dev.barrikeit.model.repository.RoleRepository;
import dev.barrikeit.core.exception.NotFoundException;
import dev.barrikeit.core.service.base.GenericCodeService;
import dev.barrikeit.service.dto.RoleDto;
import dev.barrikeit.service.mapper.RoleMapper;
import dev.barrikeit.util.constants.ExceptionConstants;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class RoleService extends GenericCodeService<Role, Long, String, RoleDto> {
  private final RoleRepository repository;
  private final RoleMapper mapper;

  public RoleService(RoleRepository repository, RoleMapper mapper) {
    super(repository, mapper);
    this.repository = repository;
    this.mapper = mapper;
  }

  /** Like core's, with a translated error. */
  @Override
  @Transactional(readOnly = true)
  public RoleDto findByCode(String code) {
    return repository
        .findByCode(code)
        .map(mapper::toDto)
        .orElseThrow(() -> new NotFoundException(ExceptionConstants.ERROR_NOT_FOUND, code));
  }
}
