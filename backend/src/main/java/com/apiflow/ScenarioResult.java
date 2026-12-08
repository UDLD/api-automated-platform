package com.apiflow;

import jakarta.persistence.*;

@Entity
@Table(name = "scenario_run")
public class ScenarioResult {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  public Long runId;

  @Column(name = "scenario_version_id")
  public Long scenarioId;

  public String name;
  public String status;
  public String errorSummary;
}
