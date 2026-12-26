package dev.barrikeit.config;

import dev.barrikeit.core.security.config.SecurityProperties;
import java.util.Arrays;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

/**
 * STOMP over WebSocket. Core secures it without any code here: it checks the login and the
 * destination of each frame, and closes the sockets whose login has ended.
 */
@Slf4j
@Configuration
@EnableWebSocketMessageBroker
@RequiredArgsConstructor
public class WebSocketConfiguration implements WebSocketMessageBrokerConfigurer {

  private final ApplicationProperties.ServerProperties serverProperties;
  private final SecurityProperties securityProperties;

  @Bean
  public TaskScheduler heartbeatScheduler() {
    ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    scheduler.setPoolSize(1);
    scheduler.setThreadNamePrefix("ws-heartbeat-");
    scheduler.initialize();
    return scheduler;
  }

  /**
   * Register the STOMP endpoint, without SockJS. Browsers can only connect from the origins in
   * {@code security.cors.allowed.origins}, or from this same origin.
   */
  @Override
  public void registerStompEndpoints(StompEndpointRegistry registry) {
    String apiPath = serverProperties.getServlet().getApiPath();
    registry.addEndpoint(apiPath + "/ws").setAllowedOriginPatterns(allowedOrigins());
  }

  /**
   * Configure the message broker. Simple in-memory broker; swap for RabbitMQ/ActiveMQ when you need
   * persistence.
   */
  @Override
  public void configureMessageBroker(MessageBrokerRegistry registry) {
    registry
        .enableSimpleBroker("/topic", "/queue")
        .setHeartbeatValue(new long[] {10000, 10000}) // both ways, every 10s
        .setTaskScheduler(heartbeatScheduler());
    registry.setApplicationDestinationPrefixes("/app");
    registry.setUserDestinationPrefix("/user");
  }

  /** None if CORS is disabled, which leaves only this same origin. */
  private String[] allowedOrigins() {
    SecurityProperties.CorsProperties cors = securityProperties.getCors();
    if (cors == null
        || !Boolean.TRUE.equals(cors.getEnabled())
        || cors.getAllowed() == null
        || cors.getAllowed().getOrigins() == null) {
      return new String[0];
    }
    return Arrays.stream(cors.getAllowed().getOrigins().split(","))
        .map(String::trim)
        .filter(origin -> !origin.isEmpty())
        .toArray(String[]::new);
  }
}
