package com.apiflow;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "inspection_job")
public class InspectionJob {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @com.fasterxml.jackson.annotation.JsonIgnore
  public Long projectId;

  public String ownerUsername;
  public String name;

  @com.fasterxml.jackson.annotation.JsonIgnore
  public Long environmentId;

  public String environmentCode;

  @Column(columnDefinition = "LONGTEXT")
  public String scenarioIds;

  @Column(columnDefinition = "LONGTEXT")
  @com.fasterxml.jackson.annotation.JsonIgnore
  public String scenarioEnvironmentsJson = "{}";

  @Column(columnDefinition = "LONGTEXT")
  public String paramsJson = "{}";

  public String scheduleType;
  public String cronExpression;
  public Integer intervalSeconds;
  public String zoneId = "Asia/Shanghai";
  public boolean enabled;
  public boolean deleted;
  public Instant nextFireAt;
  public Long activeRunId;
  public int timeoutSeconds = 1800;
  public boolean failFast;

  public String createdBy;
  public String updatedBy;
  public Instant updatedAt;

  public Instant createdAt = Instant.now();

  @Version
  public Long version;
}
