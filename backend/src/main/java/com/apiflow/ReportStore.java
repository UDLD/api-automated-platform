package com.apiflow;

import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReportStore {

  private final ScenarioResults scenarios;
  private final StepResults steps;
  private final Payloads payloads;
  private final Runs runs;
  private final Access access;

  public ReportStore(
    ScenarioResults s,
    StepResults st,
    Payloads p,
    Runs r,
    Access a
  ) {
    scenarios = s;
    steps = st;
    payloads = p;
    runs = r;
    access = a;
  }

  @Transactional
  public void save(Long runId, List<Object> results) {
    for (Object item : results) {
      Map<String, Object> r = Json.obj(item);
      Long scenarioId = Long.valueOf(Json.str(r.get("id")));
      ScenarioResult scenario = scenarios
        .findByRunIdAndScenarioId(runId, scenarioId)
        .orElseGet(ScenarioResult::new);
      scenario.runId = runId;
      scenario.scenarioId = scenarioId;
      scenario.name = Json.str(r.get("name"));
      scenario.status = Json.str(r.get("status"));
      scenario.errorSummary = shorten(Json.str(r.get("error")));
      scenarios.saveAndFlush(scenario);
      for (Object value : Json.arr(r.get("steps"))) {
        Map<String, Object> s = Json.obj(value);
        String key = Json.str(s.get("key"));
        StepResult st = steps.findByStepKey(key).orElseGet(StepResult::new);
        if (st.id != null && !"RUNNING".equals(st.status)) continue;
        st.scenarioRunId = scenario.id;
        st.stepKey = key;
        st.parentKey = Json.str(s.get("parent"));
        st.stepId = Json.str(s.get("id"));
        st.iteration = Json.num(s.get("iteration"), 0);
        st.status = Json.str(s.get("status"));
        st.durationMs = Long.valueOf(Json.str(s.getOrDefault("durationMs", 0)));
        Map<String, Object> summary = new LinkedHashMap<>(s);
        Map<String, Object> payload = new LinkedHashMap<>();
        for (String field : List.of(
          "request",
          "response",
          "extracts",
          "assertions"
        )) {
          if (summary.containsKey(field)) payload.put(
            field,
            summary.remove(field)
          );
        }
        st.detail = Json.write(summary);
        steps.saveAndFlush(st);
        if ("RUNNING".equals(st.status)) continue;
        Payload p = payloads.findByStepRunId(st.id).orElseGet(Payload::new);
        p.stepRunId = st.id;
        p.document = Json.write(payload);
        payloads.save(p);
      }
    }
  }

  public List<Object> summary(List<Object> results) {
    return results
      .stream()
      .map(item -> {
        Map<String, Object> result = new LinkedHashMap<>(Json.obj(item));
        result.remove("steps");
        return (Object) result;
      })
      .toList();
  }

  public List<Object> detail(Long runId) {
    return scenarios
      .findByRunIdOrderByIdAsc(runId)
      .stream()
      .map(s -> {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("scenarioRunId", s.id);
        out.put("id", s.scenarioId);
        out.put("name", s.name);
        out.put("status", s.status);
        out.put("error", s.errorSummary);
        out.put(
          "steps",
          steps
            .findByScenarioRunIdOrderByIdAsc(s.id)
            .stream()
            .map(st -> {
              Map<String, Object> d = Json.map(st.detail);
              d.put("stepRunId", st.id);
              d.put("status", st.status);
              return d;
            })
            .toList()
        );
        return (Object) out;
      })
      .toList();
  }

  public Object stepPage(Long id, int page) {
    ScenarioResult s = scenarios.findById(id).orElseThrow();
    access.checkRun(runs.findById(s.runId).orElseThrow());
    var p = steps.findByScenarioRunId(
      id,
      org.springframework.data.domain.PageRequest.of(
        Math.max(0, page),
        50,
        org.springframework.data.domain.Sort.by("id")
      )
    );
    return Map.of("items", p.getContent(), "total", p.getTotalElements());
  }

  public Object payload(Long id) {
    StepResult st = steps.findById(id).orElseThrow();
    ScenarioResult s = scenarios.findById(st.scenarioRunId).orElseThrow();
    access.checkRun(runs.findById(s.runId).orElseThrow());
    if ("RUNNING".equals(st.status)) return Map.of("pending", true);
    return payloads
      .findByStepRunId(id)
      .map(p -> Json.map(p.document))
      .orElseGet(() -> Map.of("expired", true));
  }

  @Transactional
  public void finishOpenSteps(Long runId, String status) {
    steps.finishOpenSteps(runId, "PASSED".equals(status) ? "SKIPPED" : status);
  }

  @Transactional
  public void deleteDetails(Long runId) {
    payloads.deleteForRun(runId);
    steps.deleteForRun(runId);
    scenarios.deleteForRun(runId);
  }

  private String shorten(String s) {
    return s.substring(0, Math.min(s.length(), 250));
  }
}
