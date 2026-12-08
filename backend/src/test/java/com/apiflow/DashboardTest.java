package com.apiflow;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
  properties = {
    "spring.datasource.url=jdbc:h2:mem:integration;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "platform.password=test-password",
    "platform.secret-key=test-encryption-key-with-more-than-32-characters",
    "platform.allowed-hosts=localhost",
    "platform.worker-enabled=false",
  }
)
@Transactional
class DashboardTest {

  @Autowired
  DashboardController dashboard;

  @Autowired
  Definitions definitions;

  @Autowired
  Runs runs;

  @Autowired
  ScenarioResults results;

  String creator = "dashboard-test-" + UUID.randomUUID();

  Definition definition(String kind) {
    Definition d = new Definition();
    d.kind = kind;
    d.name = "中文测试";
    d.document = "{}";
    d.createdBy = creator;
    d.createdAt = Instant.parse("2026-12-01T00:00:00Z");
    return definitions.saveAndFlush(d);
  }

  Run execution(Definition d, String state, int day, boolean hidden) {
    Run r = new Run();
    r.name = "result";
    r.status = state;
    r.hiddenFromHistory = hidden;
    r.createdAt = Instant.parse("2026-12-0" + day + "T00:00:00Z");
    r.finishedAt = r.createdAt;
    r.snapshot = "{}";
    r = runs.saveAndFlush(r);
    ScenarioResult s = new ScenarioResult();
    s.runId = r.id;
    s.scenarioId = d.id;
    s.name = d.name;
    s.status = state;
    results.saveAndFlush(s);
    return r;
  }

  Map<String, Object> view(String type, String status, String from, String to) {
    return dashboard.view(type, creator, from, to, status, "中文", 0, 20);
  }

  Map<String, Object> metrics(Map<String, Object> v) {
    return Json.obj(v.get("metrics"));
  }

  @Test
  void latestFinishedResultIncludesHiddenDebugButIgnoresRunning() {
    var a = definition("SIMPLE_CASE");
    var b = definition("SCENARIO");
    definition("SCENARIO");
    execution(a, "FAILED", 2, false);
    var last = execution(a, "PASSED", 3, true);
    execution(a, "RUNNING", 4, true);
    execution(b, "FAILED", 2, false);
    var v = view("", "", "", "");
    var m = metrics(v);
    assertEquals(3, m.get("cases"));
    assertEquals(1L, m.get("passed"));
    assertEquals(1L, m.get("failed"));
    assertEquals(1L, m.get("unexecuted"));
    assertEquals(50.0, m.get("successRate"));
    var rows = Json.arr(v.get("items"));
    assertEquals("FAILED", Json.obj(rows.get(0)).get("status"));
    var row = rows
      .stream()
      .map(Json::obj)
      .filter(r -> r.get("id").equals(a.id))
      .findFirst()
      .orElseThrow();
    assertEquals(last.id, ((Number) row.get("runId")).longValue());
    assertEquals(1, view("", "FAILED", "", "").get("total"));
    assertEquals(
      100.0,
      metrics(view("SIMPLE_CASE", "", "", "")).get("successRate")
    );
  }

  @Test
  void creationWindowIsHalfOpenAndDeletedCasesExcluded() {
    var a = definition("SCENARIO");
    execution(a, "PASSED", 2, false);
    var deleted = definition("SCENARIO");
    deleted.deleted = true;
    definitions.saveAndFlush(deleted);
    assertEquals(
      1,
      metrics(view("", "", "2026-12-01T00:00:00Z", "2026-12-02T00:00:00Z")).get(
        "cases"
      )
    );
    assertEquals(
      0,
      metrics(view("", "", "2026-11-30T00:00:00Z", "2026-12-01T00:00:00Z")).get(
        "cases"
      )
    );
    assertNull(metrics(view("SIMPLE_CASE", "", "", "")).get("successRate"));
  }

  @Test
  void canceledIsSeparateAndDeletionRevealsPreviousResult() {
    var a = definition("SCENARIO");
    execution(a, "PASSED", 2, false);
    var latest = execution(a, "CANCELED", 3, false);
    assertEquals(1L, metrics(view("", "", "", "")).get("other"));
    assertNull(metrics(view("", "", "", "")).get("successRate"));
    results.deleteForRun(latest.id);
    runs.deleteById(latest.id);
    runs.flush();
    assertEquals(100.0, metrics(view("", "", "", "")).get("successRate"));
  }

  @Test
  void rejectsInvalidFilters() {
    assertThrows(Exception.class, () -> view("INVALID", "", "", ""));
    assertThrows(Exception.class, () -> view("", "", "bad", ""));
  }
}
