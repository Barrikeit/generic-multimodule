package dev.barrikeit.service;

import dev.barrikeit.config.ApplicationProperties;
import dev.barrikeit.core.web.filter.CorrelationIdFilter;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Deletes, every hour, the accounts that nobody verified in time: see {@link
 * UnverifiedAccountService}. Several copies of the application can do it at once. It is not in
 * generic-core because generic-ws must not.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UnverifiedAccountsTask {

  private static final int FIRST_RUN_MINUTES = 5;
  private static final int BATCH_SIZE = 100;

  private final UnverifiedAccountService service;
  private final ApplicationProperties.AccountProperties accountProperties;

  // Its own thread: the first time there can be many, and the server status has to be written meanwhile
  private final ScheduledThreadPoolExecutor executor =
      new ScheduledThreadPoolExecutor(
          1, Thread.ofPlatform().name("unverified-accounts").daemon().factory());

  private volatile boolean stopping;

  @EventListener(ApplicationReadyEvent.class)
  public void start() {
    if (!accountProperties.isDeleteUnverified()) {
      log.info("Unverified accounts are not deleted (accounts.delete-unverified)");
      return;
    }
    log.info(
        "Unverified accounts registered more than {} ago are deleted, from {} minutes from now",
        accountProperties.getUnverifiedRetention(),
        FIRST_RUN_MINUTES);
    executor.scheduleWithFixedDelay(this::run, FIRST_RUN_MINUTES, 60, TimeUnit.MINUTES);
  }

  /** The lines that a run writes in the log have an id of their own, like those of a request. */
  private void run() {
    try (var id = MDC.putCloseable(CorrelationIdFilter.MDC_KEY, UUID.randomUUID().toString())) {
      deleteOld();
    } catch (Exception e) { // the executor would not run it again
      log.error("Failed to look for unverified accounts: {}", e.getClass().getSimpleName());
    }
  }

  /** One transaction for each account. The ones that fail stay for the next run. */
  public int deleteOld() {
    int deleted = 0;
    int failed = 0;
    try {
      UUID last = new UUID(0, 0);
      List<UUID> batch;
      do {
        batch = service.findCandidates(last, BATCH_SIZE);
        for (UUID id : batch) {
          if (stopping) {
            return deleted;
          }
          try {
            if (service.deleteIfOld(id)) {
              deleted++;
            }
          } catch (Exception e) { // its message can quote the data
            failed++;
            log.error(
                "Failed to delete unverified account {}: {}", id, e.getClass().getSimpleName());
          }
          last = id;
        }
      } while (batch.size() == BATCH_SIZE);
      return deleted;
    } finally {
      log.info("Unverified accounts: {} deleted, {} failed", deleted, failed);
    }
  }

  /** Waits for the account that is being deleted, and leaves the rest for the next start. */
  @PreDestroy
  void stop() throws InterruptedException {
    stopping = true;
    executor.shutdown();
    if (!executor.awaitTermination(3, TimeUnit.SECONDS)) {
      executor.shutdownNow();
      log.error("Failed to finish deleting an unverified account: the application is stopping");
    }
  }
}
