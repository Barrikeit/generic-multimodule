package dev.barrikeit;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

import dev.barrikeit.core.exception.UnauthorizedException;
import dev.barrikeit.model.repository.UserRepository;
import dev.barrikeit.security.auth.BasicUserDetailsService;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

/** The time of an answer must not tell whether a username exists. No user does here. */
class LoginTimeTest {

  private final PasswordEncoder encoder =
      spy(PasswordEncoderFactories.createDelegatingPasswordEncoder());
  private final BasicUserDetailsService logins =
      new BasicUserDetailsService(mock(UserRepository.class), null, null, null);

  LoginTimeTest() {
    ReflectionTestUtils.setField(logins, "passwordEncoder", encoder);
  }

  @Test
  void anUnknownUserCostsAPasswordCheck() {
    assertRefused("wrong");
    verify(encoder).matches(eq("wrong"), startsWith("{bcrypt}"));
  }

  /** Nor is it checked for a user who exists. */
  @Test
  void aPasswordThatIsTooLongIsNotChecked() {
    assertRefused("x".repeat(73));
    verify(encoder, never()).matches(any(), any());
  }

  private void assertRefused(String password) {
    assertThatThrownBy(() -> logins.authenticate("nobody", password))
        .isInstanceOf(UnauthorizedException.class)
        .hasMessageContaining("exception.auth.bad-credentials");
  }
}
