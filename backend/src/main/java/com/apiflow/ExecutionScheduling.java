package com.apiflow;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration
public class ExecutionScheduling {

  @Bean
  public ThreadPoolTaskScheduler accountTokenScheduler() {
    return scheduler("apiflow-account-refresh-");
  }

  @Bean
  public ThreadPoolTaskScheduler manualExecutionScheduler() {
    return scheduler("apiflow-manual-dispatch-");
  }

  // Default scheduler also retains existing inspection, heartbeat and maintenance jobs.
  @Bean
  public ThreadPoolTaskScheduler taskScheduler() {
    return scheduler("apiflow-background-dispatch-");
  }

  private ThreadPoolTaskScheduler scheduler(String prefix) {
    ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    scheduler.setPoolSize(1);
    scheduler.setThreadNamePrefix(prefix);
    scheduler.setRemoveOnCancelPolicy(true);
    return scheduler;
  }
}
