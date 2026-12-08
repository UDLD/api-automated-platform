package com.apiflow;

import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ScenarioResults extends JpaRepository<ScenarioResult, Long> {
  List<ScenarioResult> findByRunIdOrderByIdAsc(Long runId);
  Optional<ScenarioResult> findByRunIdAndScenarioId(
    Long runId,
    Long scenarioId
  );

  @org.springframework.data.jpa.repository.Modifying
  @org.springframework.data.jpa.repository.Query(
    "delete from ScenarioResult sr where sr.runId=:runId"
  )
  void deleteForRun(
    @org.springframework.data.repository.query.Param("runId") Long runId
  );
}
