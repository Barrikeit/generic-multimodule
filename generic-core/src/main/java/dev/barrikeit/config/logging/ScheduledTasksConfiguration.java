package dev.barrikeit.config.logging;

import dev.barrikeit.core.monitoring.ServerStatusConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Without the import, the server status is no longer written in the log. {@code @EnableScheduling}
 * must stay: core also needs it to delete the expired sessions every hour.
 */
@Configuration
@EnableScheduling
@Import(ServerStatusConfiguration.class)
public class ScheduledTasksConfiguration {}
