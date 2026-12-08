package com.apiflow;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(
  name = "job_run",
  uniqueConstraints = {
    @UniqueConstraint(columnNames = { "jobId", "scheduledAt" }),
    @UniqueConstraint(columnNames = { "jobId", "idempotencyKey" }),
  }
)
public class Run {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @com.fasterxml.jackson.annotation.JsonIgnore
  public Long projectId;

  @Column(nullable = false)
  public boolean hiddenFromHistory;

  public String ownerUsername;
  public String environmentCode;
  public Long jobId;
  public String name;
  public String triggerType;
  public Instant scheduledAt;
  public String idempotencyKey;
  public String status = "QUEUED";
  public Instant createdAt = Instant.now();
  public Instant startedAt;
  public Instant finishedAt;
  public Instant heartbeatAt;
  public boolean cancelRequested;
  public int totalCount;
  public int passedCount;
  public int failedCount;
  public int skippedCount;
  public int timeoutSeconds = 1800;

  @Column(columnDefinition = "LONGTEXT")
  public String snapshot;

  @Column(columnDefinition = "LONGTEXT")
  public String result = "[]";

  public String errorSummary;

  @Version
  public Long version;
}
