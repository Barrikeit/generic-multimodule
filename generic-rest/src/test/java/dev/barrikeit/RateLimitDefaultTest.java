package dev.barrikeit;

import static org.assertj.core.api.Assertions.assertThat;

import dev.barrikeit.core.security.config.SecurityProperties;
import dev.barrikeit.core.security.filter.RateLimitingFilter;
import dev.barrikeit.security.config.SecurityConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** Without a rate-limit block in the settings. */
class RateLimitDefaultTest {

  private final SecurityProperties properties = new SecurityProperties();

  @Test
  void theLimitIsOn() throws Exception {
    RateLimitingFilter limiter = limiter();
    for (int i = 0; i < 5; i++) assertThat(login(limiter)).isEqualTo(200);
    assertThat(login(limiter)).isEqualTo(429);
  }

  @Test
  void itCanBeTurnedOff() throws Exception {
    var off = new SecurityProperties.RateLimitProperties();
    off.setEnabled(false);
    properties.setRateLimit(off);
    RateLimitingFilter limiter = limiter();
    for (int i = 0; i < 6; i++) assertThat(login(limiter)).isEqualTo(200);
  }

  private RateLimitingFilter limiter() {
    return new SecurityConfiguration(null, properties, null, null, null, null)
        .rateLimitingFilter();
  }

  private static int login(RateLimitingFilter limiter) throws Exception {
    var response = new MockHttpServletResponse();
    limiter.doFilter(
        new MockHttpServletRequest("POST", "/api/v1/auth/login"), response, new MockFilterChain());
    return response.getStatus();
  }
}
