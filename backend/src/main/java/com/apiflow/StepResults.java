package com.apiflow;

import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StepResults extends JpaRepository<StepResult, Long> {
  Optional<StepResult> findByStepKey(String stepKey);
  List<StepResult> findByScenarioRunIdOrderByIdAsc(Long scenarioRunId);
  Page<StepResult> findByScenarioRunId(Long scenarioRunId, Pageable p);

  @org.springframework.data.jpa.repository.Modifying
  @org.springframework.data.jpa.repository.Query(
    "delete from StepResult st where st.scenarioRunId in (select sr.id from ScenarioResult sr where sr.runId=:runId)"
  )
  void deleteForRun(
    @org.springframework.data.repository.query.Param("runId") Long runId
  );
}
