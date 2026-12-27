package dev.barrikeit.service.filter.specification;

import dev.barrikeit.model.domain.User;
import dev.barrikeit.service.filter.UserFilter;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import lombok.AllArgsConstructor;
import lombok.Builder;
import org.springframework.data.jpa.domain.Specification;

/** Users whose security record has, or does not have, a value in a yes/no field. */
@Builder(toBuilder = true)
@AllArgsConstructor
public class SecurityFlagSpecification implements Specification<User> {

  private final String flag;
  private final boolean value;
  private final boolean negated;

  @Override
  public Predicate toPredicate(
      Root<User> root, CriteriaQuery<?> query, CriteriaBuilder criteriaBuilder) {
    // With get, all the conditions share one join. With join, a hundred of them took 17 seconds
    Path<Boolean> path = root.get(UserFilter.SECURITY).get(flag);
    return negated
        ? criteriaBuilder.notEqual(path, value)
        : criteriaBuilder.equal(path, value);
  }
}
