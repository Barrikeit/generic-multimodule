package dev.barrikeit.service.filter.specification;

import dev.barrikeit.model.domain.Role;
import dev.barrikeit.model.domain.User;
import dev.barrikeit.util.constants.EntityConstants;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.query.QueryUtils;

/**
 * Only sorts, it filters nothing. By roles, a user is placed by the alphabetically first of its role
 * codes: the join that Spring Data makes for a collection gives one row for each role, so that pages
 * would repeat users and skip others.
 *
 * <p>The search must have no other sort, because Spring Data would replace this one with it.
 */
@AllArgsConstructor
public class UserOrderSpecification implements Specification<User> {

  private final Sort sort;

  @Override
  public Predicate toPredicate(
      Root<User> root, CriteriaQuery<?> query, CriteriaBuilder criteriaBuilder) {
    // The other query of a page counts the users, and cannot be sorted
    if (sort.isSorted() && query.getResultType() == User.class) {
      List<Order> orders = new ArrayList<>();
      for (Sort.Order order : sort) {
        if (order.getProperty().equals(EntityConstants.ROLES)) {
          Subquery<String> code = firstRoleCode(root, query, criteriaBuilder);
          orders.add(order.isAscending() ? criteriaBuilder.asc(code) : criteriaBuilder.desc(code));
        } else {
          orders.addAll(QueryUtils.toOrders(Sort.by(order), root, criteriaBuilder));
        }
      }
      query.orderBy(orders);
    }
    return null;
  }

  private static Subquery<String> firstRoleCode(
      Root<User> root, CriteriaQuery<?> query, CriteriaBuilder criteriaBuilder) {
    Subquery<String> code = query.subquery(String.class);
    Join<User, Role> role = code.correlate(root).join(EntityConstants.ROLES);
    return code.select(criteriaBuilder.least(role.<String>get(EntityConstants.CODE)));
  }
}
