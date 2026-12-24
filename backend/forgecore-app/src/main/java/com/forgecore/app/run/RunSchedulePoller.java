package com.forgecore.app.run;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "forgecore.run-schedules.enabled", havingValue = "true")
public class RunSchedulePoller {
  private final RunScheduleService schedules;

  public RunSchedulePoller(RunScheduleService schedules) {
    this.schedules = schedules;
  }

  @Scheduled(fixedDelayString = "${forgecore.run-schedules.poll-ms:15000}")
  public void poll() {
    schedules.poll();
  }
}
