package dev.barrikeit.model.repository;

import dev.barrikeit.model.domain.User;
import dev.barrikeit.core.springframework.data.repository.FilterBaseRepository;
import dev.barrikeit.core.springframework.data.repository.GenericRepository;
import java.util.Optional;
import java.util.UUID;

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
}
