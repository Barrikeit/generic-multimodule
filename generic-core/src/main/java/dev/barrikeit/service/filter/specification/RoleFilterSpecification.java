package dev.barrikeit.service.filter.specification;

import dev.barrikeit.model.domain.Role;
import dev.barrikeit.model.domain.User;
import dev.barrikeit.util.constants.EntityConstants;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.util.Set;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import org.springframework.data.jpa.domain.Specification;

/**
 * Users who have all of these roles. One subquery for all of them, whatever their number: with a join
 * for each one, a search with thirty took half a minute.
 */
@Builder(toBuilder = true)
@AllArgsConstructor
public class RoleFilterSpecification implements Specification<User> {

  private final Set<String> roles;

  @Override
  public Predicate toPredicate(
      Root<User> root, CriteriaQuery<?> query, CriteriaBuilder criteriaBuilder) {
    Subquery<UUID> found = query.subquery(UUID.class);
    Root<User> user = found.from(User.class);
    Join<User, Role> role = user.join(EntityConstants.ROLES);
    Path<UUID> id = user.get(EntityConstants.ID);
    // A user has each role once, and each code is one role
    found
        .select(id)
        .where(role.get(EntityConstants.CODE).in(roles))
        .groupBy(id)
        .having(criteriaBuilder.equal(criteriaBuilder.count(role), (long) roles.size()));
    return root.get(EntityConstants.ID).in(found);
  }
}
