package dev.barrikeit.model.repository;

import dev.barrikeit.model.domain.User;
import dev.barrikeit.model.domain.UserSecurity;
import dev.barrikeit.core.springframework.data.repository.FilterBaseRepository;
import dev.barrikeit.core.springframework.data.repository.GenericRepository;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface UserRepository extends GenericRepository<User, UUID>, FilterBaseRepository<User> {

  // With lower, like the unique indexes: IgnoreCase uses upper, which makes equal some letters that
  // lower doesn't, such as i and the Turkish ı, so that two users could be found where one is expected

  @Query("select u from User u where lower(u.username) = lower(:username)")
  Optional<User> findByUsernameEqualsIgnoreCase(@Param("username") String username);

  @Query("select u from User u where lower(u.email) = lower(:email)")
  Optional<User> findByEmailEqualsIgnoreCase(@Param("email") String email);

  Optional<User> findByUsernameEqualsIgnoreCaseAndEmailEqualsIgnoreCase(String user, String email);

  @Query("select u from User u inner join u.security s where s.verificationToken = :token")
  Optional<User> findByVerificationToken(@Param("token") String token);

  boolean existsBySecurityVerificationToken(String token);

  boolean existsBySecurityResetCode(String resetCode);

  /**
   * Locks the account until the transaction ends. Whoever changes its password, its security or its
   * sessions calls this first, and decides on what it reads afterwards: otherwise, a ban made in
   * between would be lost.
   *
   * <p>If the transaction has already read the user, Hibernate keeps the old values. The queries below
   * find the account to lock without reading it.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select s from UserSecurity s where s.id = :id")
  Optional<UserSecurity> lockSecurity(@Param("id") UUID id);

  @Query("select u.id as id, u.password as password from User u where lower(u.username) = lower(:username)")
  Optional<Credentials> findCredentialsByUsername(@Param("username") String username);

  @Query("select u.id as id, u.password as password from User u where u.id = :id")
  Optional<Credentials> findCredentialsById(@Param("id") UUID id);

  @Query("select u.id from User u where lower(u.email) = lower(:email)")
  Optional<UUID> findIdByEmail(@Param("email") String email);

  @Query("select s.id from UserSecurity s where s.verificationToken = :token")
  Optional<UUID> findIdByVerificationToken(@Param("token") String token);

  @Query("select s.id from UserSecurity s where s.resetCode = :resetCode")
  Optional<UUID> findIdByResetCode(@Param("resetCode") String resetCode);

  @Query("select count(u) > 0 from User u where u.id = :id and lower(u.username) = lower(:username)")
  boolean isUsernameOf(@Param("id") UUID id, @Param("username") String username);

  interface Credentials {
    UUID getId();

    String getPassword();
  }
}
