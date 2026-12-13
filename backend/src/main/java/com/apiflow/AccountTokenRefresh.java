package com.apiflow;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
  name = "platform.worker-enabled",
  havingValue = "true",
  matchIfMissing = true
)
public class AccountTokenRefresh {

  private final AccountAuthentication accounts;

  public AccountTokenRefresh(AccountAuthentication a) {
    accounts = a;
  }

  @Scheduled(
    fixedDelay = 30000,
    initialDelay = 30000,
    scheduler = "accountTokenScheduler"
  )
  public void refresh() {
    for (Long id : accounts.refreshCandidates())
      try {
        accounts.refreshDue(id);
      } catch (Exception ignored) {
        /* Sanitized diagnostics are persisted by the account service. */
      }
  }
}
