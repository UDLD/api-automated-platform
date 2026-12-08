package com.apiflow;

import jakarta.persistence.*;

@Entity
@Table(name = "step_run")
public class StepResult {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  public Long scenarioRunId;

  @Column(unique = true)
  public String stepKey;

  public String parentKey;
  public String stepId;
  public int iteration;
  public String status;
  public Long durationMs;

  @Column(columnDefinition = "LONGTEXT")
  public String detail;
}
