package dev.barrikeit.service.filter;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.Getter;
import dev.barrikeit.service.dto.UserDto;
import dev.barrikeit.core.service.filter.base.BaseFilterBuilder;
import dev.barrikeit.service.filter.specification.RoleFilterSpecification;
import dev.barrikeit.service.filter.specification.SecurityFlagSpecification;
import dev.barrikeit.service.filter.specification.UserOrderSpecification;
import dev.barrikeit.core.service.filter.specification.base.SearchCriteria;
import dev.barrikeit.core.service.filter.specification.base.SearchOperation;
import dev.barrikeit.util.constants.EntityConstants;
import dev.barrikeit.util.constants.ExceptionConstants;
import dev.barrikeit.core.exception.BadRequestException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.util.ObjectUtils;

@Getter
public class UserFilterBuilder extends BaseFilterBuilder<UserDto, UserFilter> {

  /** Has the sort of the search, which the page does not. */
  private final UserOrderSpecification order;

  public UserFilterBuilder(Pageable page, String search) {
    super(page, search);
    // Once the names are validated: core only accepts keys that start with a field of the entity
    getFilters().stream()
        .filter(param -> param.getSpecification() instanceof SecurityFlagSpecification)
        .forEach(param -> param.setKey(UserFilter.SECURITY.concat(".").concat(param.getKey())));
    mergeRoles();
    this.order = new UserOrderSpecification(getPage().getSort());
    setPage(PageRequest.of(page.getPageNumber(), page.getPageSize()));
  }

  /** All the roles are a single condition, so that a search with many is not slow. */
  private void mergeRoles() {
    List<SearchCriteria> params =
        getFilters().stream()
            .filter(param -> param.getKey().equals(UserFilter.FILTER_ROLES))
            .toList();
    if (!params.isEmpty()) {
      Set<String> roles =
          params.stream().map(param -> (String) param.getValue()).collect(Collectors.toSet());
      getFilters().removeAll(params);
      SearchCriteria all = params.get(0);
      all.setSpecification(RoleFilterSpecification.builder().roles(roles).build());
      getFilters().add(all);
    }
  }

  @Override
  public UserFilter customFilter(List<SearchCriteria> params) {
    UserFilter result = new UserFilter();
    params.forEach(
        param -> {
          switch (param.getKey()) {
            case UserFilter.FILTER_USERNAME -> param.setValue(param.getValue());
            case UserFilter.FILTER_ENABLED, UserFilter.FILTER_BANNED ->
                param.setSpecification(securityFlag(param));
            default -> {}
          }
        });

    return result;
  }

  private static SecurityFlagSpecification securityFlag(SearchCriteria param) {
    boolean valid =
        ObjectUtils.nullSafeEquals(param.getValue(), "true")
            || ObjectUtils.nullSafeEquals(param.getValue(), "false");
    boolean comparable =
        switch (param.getOperation()) {
          case EQUALITY, EXACT, NEGATION -> true;
          default -> false;
        };
    if (!valid || !comparable) {
      throw new BadRequestException(ExceptionConstants.ERROR_INVALID_FILTER, param.getKey());
    }
    return SecurityFlagSpecification.builder()
        .flag(param.getKey())
        .value(Boolean.parseBoolean((String) param.getValue()))
        .negated(param.getOperation() == SearchOperation.NEGATION)
        .build();
  }

  /** Ends by id: with equal values, as in yes/no fields, pages would repeat users and skip others. */
  @Override
  public Sort getSort() {
    Sort sort = super.getSort();
    return sort.isSorted() ? sort.and(Sort.by(EntityConstants.ID)) : sort;
  }

  @Override
  public Sort.Order assignPropertyOrder(String property, Sort.Order order) {
    String propertyOrder =
        switch (property) {
          case UserFilter.FILTER_ENABLED, UserFilter.FILTER_BANNED ->
              UserFilter.SECURITY.concat(".").concat(property);
          default -> property;
        };

    return new Sort.Order(order.getDirection(), propertyOrder);
  }
}
