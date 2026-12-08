package com.apiflow;

import java.sql.Timestamp;
import java.time.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class Maintenance {

  private final JdbcTemplate jdbc;

  public Maintenance(JdbcTemplate j) {
    jdbc = j;
  }

  @Scheduled(initialDelay = 60000, fixedDelay = 3600000)
  @Transactional
  public void retain() {
    var payloads = jdbc.queryForList(
      "SELECT p.id FROM execution_payload p JOIN step_run s ON p.step_run_id=s.id JOIN scenario_run c ON s.scenario_run_id=c.id JOIN job_run r ON c.run_id=r.id WHERE r.finished_at < ? LIMIT 500",
      Long.class,
      Timestamp.from(Instant.now().minus(Duration.ofDays(30)))
    );
    for (Long id : payloads)
      jdbc.update("DELETE FROM execution_payload WHERE id=?", id);
    var runs = jdbc.queryForList(
      "SELECT id FROM job_run WHERE finished_at < ? AND status NOT IN ('QUEUED','RUNNING') LIMIT 100",
      Long.class,
      Timestamp.from(Instant.now().minus(Duration.ofDays(180)))
    );
    for (Long id : runs) {
      jdbc.update(
        "DELETE FROM execution_payload WHERE step_run_id IN (SELECT s.id FROM step_run s JOIN scenario_run c ON s.scenario_run_id=c.id WHERE c.run_id=?)",
        id
      );
      jdbc.update(
        "DELETE FROM step_run WHERE scenario_run_id IN (SELECT id FROM scenario_run WHERE run_id=?)",
        id
      );
      jdbc.update("DELETE FROM scenario_run WHERE run_id=?", id);
      jdbc.update("DELETE FROM job_run WHERE id=?", id);
    }
  }
}
