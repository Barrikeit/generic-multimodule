package dev.barrikeit.service.filter;

import java.util.List;
import lombok.Getter;
import dev.barrikeit.service.dto.UserDto;
import dev.barrikeit.core.service.filter.base.BaseFilterBuilder;
import dev.barrikeit.service.filter.specification.RoleFilterSpecification;
import dev.barrikeit.service.filter.specification.SecurityFlagSpecification;
import dev.barrikeit.core.service.filter.specification.base.SearchCriteria;
import dev.barrikeit.core.service.filter.specification.base.SearchOperation;
import dev.barrikeit.util.constants.EntityConstants;
import dev.barrikeit.util.constants.ExceptionConstants;
import dev.barrikeit.core.exception.BadRequestException;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.util.ObjectUtils;

@Getter
public class UserFilterBuilder extends BaseFilterBuilder<UserDto, UserFilter> {

  public UserFilterBuilder(Pageable page, String search) {
    super(page, search);
    // Once the names are validated: core only accepts keys that start with a field of the entity
    getFilters().stream()
        .filter(param -> param.getSpecification() instanceof SecurityFlagSpecification)
        .forEach(param -> param.setKey(UserFilter.SECURITY.concat(".").concat(param.getKey())));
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
            case UserFilter.FILTER_ROLES ->
                param.setSpecification(
                    RoleFilterSpecification.builder().role((String) param.getValue()).build());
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

  @Override
  public Sort.Order assignPropertyOrder(String property, Sort.Order order) {
    String propertyOrder = property;
    if (property.equals(EntityConstants.ROLES)) {
      propertyOrder = EntityConstants.ROLES.concat(".").concat(EntityConstants.CODE);
    }

    return new Sort.Order(order.getDirection(), propertyOrder);
  }
}
