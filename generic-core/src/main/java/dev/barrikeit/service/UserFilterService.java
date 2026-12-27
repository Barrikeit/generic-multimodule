package dev.barrikeit.service;

import dev.barrikeit.model.domain.User;
import dev.barrikeit.model.repository.UserRepository;
import dev.barrikeit.core.service.base.FilterBaseService;
import dev.barrikeit.core.service.filter.base.BaseFilterBuilder;
import dev.barrikeit.service.dto.UserDto;
import dev.barrikeit.service.filter.UserFilter;
import dev.barrikeit.service.filter.UserFilterBuilder;
import dev.barrikeit.service.mapper.UserMapper;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class UserFilterService extends FilterBaseService<User, UUID, UserDto, UserFilter> {

  public UserFilterService(UserRepository repository, UserMapper mapper) {
    super(repository, mapper);
  }

  @Override
  public UserFilterBuilder instanceFilterBuilder(Pageable page, String search) {
    return new UserFilterBuilder(page, search);
  }

  /** The filters, if there are any, and the sort. */
  @Override
  public Specification<User> createSpecificationField(
      BaseFilterBuilder<UserDto, UserFilter> filterBuilder) {
    Specification<User> order = ((UserFilterBuilder) filterBuilder).getOrder();
    Specification<User> filters = super.createSpecificationField(filterBuilder);
    return filters == null ? order : filters.and(order);
  }

  /** The builder's page has no sort, so the one that was asked for is put back in the answer. */
  @Override
  @Transactional(readOnly = true)
  public Page<User> searchEntity(Pageable page, String search) {
    Page<User> found = super.searchEntity(page, search);
    Pageable asked = PageRequest.of(found.getNumber(), found.getSize(), page.getSort());
    return new PageImpl<>(found.getContent(), asked, found.getTotalElements());
  }
}
