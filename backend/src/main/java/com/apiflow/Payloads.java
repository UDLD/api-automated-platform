package com.apiflow;

import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;

public interface Payloads extends JpaRepository<Payload, Long> {
  Optional<Payload> findByStepRunId(Long stepRunId);

  @org.springframework.data.jpa.repository.Modifying
  @org.springframework.data.jpa.repository.Query(
    "delete from Payload p where p.stepRunId in (select st.id from StepResult st where st.scenarioRunId in (select sr.id from ScenarioResult sr where sr.runId=:runId))"
  )
  void deleteForRun(
    @org.springframework.data.repository.query.Param("runId") Long runId
  );
}
