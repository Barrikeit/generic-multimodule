package dev.barrikeit.service;

import dev.barrikeit.config.ApplicationProperties;
import dev.barrikeit.core.util.TimeUtil;
import dev.barrikeit.model.domain.User;
import dev.barrikeit.model.domain.UserSecurity;
import dev.barrikeit.model.repository.UserRepository;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiPredicate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deletes accounts that nobody has verified, for good. Which ones can be is only in {@link
 * UserSecurity#isUnverifiedAt}.
 */
@Service
@RequiredArgsConstructor
public class UnverifiedAccountService {

  private final UserRepository repository;
  private final ApplicationProperties.AccountProperties accountProperties;

  /** The accounts to call {@link #deleteIfOld} with, which can still keep them. In order of id. */
  @Transactional(readOnly = true)
  public List<UUID> findCandidates(UUID after, int size) {
    return repository.findIdsWaitingSince(
        TimeUtil.offsetDateTimeNow().minus(accountProperties.getUnverifiedRetention()),
        after,
        Limit.of(size));
  }

  /** Deletes the account if it is unverified and was registered too long ago. */
  @Transactional
  public boolean deleteIfOld(UUID id) {
    return delete(
        id,
        (security, now) ->
            !security
                .getRegistrationDate()
                .plus(accountProperties.getUnverifiedRetention())
                .isAfter(now));
  }

  /**
   * Makes room for a new account with that email: deletes the one that has it if it is unverified and
   * its code no longer works. It is part of the transaction of the new account, so that the old one
   * stays if the new one fails. Call it before reading any user. Returns the id of the deleted one.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public Optional<UUID> deleteIfCodeExpired(String email) {
    return repository
        .findIdByEmail(email)
        .filter(
            id ->
                delete(
                    id,
                    (security, now) ->
                        security.isCodeExpiredAt(now, accountProperties.getUnverifiedRetention())));
  }

  /**
   * With its roles and its security data. The direction stays. Nothing happens if it has been deleted
   * meanwhile.
   */
  private boolean delete(UUID id, BiPredicate<UserSecurity, OffsetDateTime> isTime) {
    Optional<User> user = repository.lockSecurity(id).flatMap(security -> repository.findById(id));
    OffsetDateTime now = TimeUtil.offsetDateTimeNow(); // once locked, which may have had to wait
    if (user.map(User::getSecurity)
        .filter(security -> security.isUnverifiedAt(now))
        .filter(security -> isTime.test(security, now))
        .isEmpty()) {
      return false;
    }
    repository.delete(user.get());
    repository.flush(); // or Hibernate would insert the new account, with the same email, before
    return true;
  }
}
