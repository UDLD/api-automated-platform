package com.apiflow;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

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
class RunManagementTest {

  @Autowired
  RunService service;

  @Autowired
  ApiController api;

  @Autowired
  Accounts accounts;

  @Autowired
  ReportStore reports;

  @Autowired
  ScenarioResults scenarios;

  @Autowired
  StepResults steps;

  @Autowired
  Payloads payloads;

  @BeforeEach
  void admin() {
    login("admin");
  }

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  void login(String name) {
    SecurityContextHolder.getContext().setAuthentication(
      UsernamePasswordAuthenticationToken.authenticated(name, "", List.of())
    );
  }

  Run run(String name, Long job, String status) {
    Run r = new Run();
    r.name = name;
    r.jobId = job;
    r.status = status;
    r.snapshot = "{}";
    r.environmentCode = "Test";
    r.triggerType = "MANUAL";
    r.ownerUsername = "admin";
    return service.runs().saveAndFlush(r);
  }

  InspectionJob job(String name) {
    InspectionJob j = new InspectionJob();
    j.name = name;
    j.scenarioIds = "[]";
    j.scheduleType = "INTERVAL";
    j.intervalSeconds = 300;
    j.ownerUsername = "admin";
    return service.jobs().saveAndFlush(j);
  }

  @Test
  void deletesFinishedRunAndAllDetailsWithoutDeletingConfigurationOrOtherRuns() {
    InspectionJob j = job("preserve job");
    Run r = run("delete record", j.id, "PASSED"),
      other = run("keep record", j.id, "FAILED");
    reports.save(
      r.id,
      List.of(
        Map.of(
          "id",
          321,
          "name",
          "scenario",
          "status",
          "PASSED",
          "steps",
          List.of(
            Map.of(
              "id",
              "http",
              "key",
              UUID.randomUUID().toString(),
              "status",
              "PASSED",
              "request",
              Map.of("url", "http://localhost"),
              "response",
              Map.of("status", 200)
            )
          )
        )
      )
    );
    ScenarioResult sr = scenarios.findByRunIdOrderByIdAsc(r.id).getFirst();
    StepResult step = steps.findByScenarioRunIdOrderByIdAsc(sr.id).getFirst();
    Long payload = payloads.findByStepRunId(step.id).orElseThrow().id;
    service.deleteRun(r.id);
    assertThrows(NoSuchElementException.class, () -> service.get(r.id));
    assertFalse(scenarios.existsById(sr.id));
    assertFalse(steps.existsById(step.id));
    assertFalse(payloads.existsById(payload));
    assertNotNull(service.get(other.id));
    assertTrue(service.jobs().existsById(j.id));
    assertThrows(NoSuchElementException.class, () -> service.deleteRun(r.id));
  }

  @Test
  void enforcesRoleAndRejectsActiveRuns() {
    for (String status : List.of("QUEUED", "RUNNING")) {
      Run r = run("active", null, status);
      assertThrows(IllegalArgumentException.class, () ->
        service.deleteRun(r.id)
      );
      assertNotNull(service.get(r.id));
    }
    Run done = run("finished", null, "CANCELED");
    Account viewer = new Account();
    viewer.username = "run_viewer_" + UUID.randomUUID();
    viewer.role = "VIEWER";
    viewer.passwordHash = "{noop}test-password";
    accounts.saveAndFlush(viewer);
    login(viewer.username);
    assertThrows(
      org.springframework.security.access.AccessDeniedException.class,
      () -> service.deleteRun(done.id)
    );
    assertThrows(
      org.springframework.security.access.AccessDeniedException.class,
      () -> service.deleteRuns(List.of(done.id))
    );
    viewer.role = "EDITOR";
    accounts.saveAndFlush(viewer);
    service.deleteRun(done.id);
  }

  @SuppressWarnings("unchecked")
  Map<String, Object> search(String term, Long jobId, int pageSize) {
    return (Map<String, Object>) api.runs(
      null,
      0,
      pageSize,
      jobId,
      term,
      null,
      null,
      null,
      null
    );
  }

  @Test
  void searchesCurrentAndHistoricalJobNamesWithLiteralWildcardsAndPagination() {
    String key = "runsearch" + UUID.randomUUID();
    InspectionJob j = job(key + " new");
    Run old = run(key + " old", j.id, "PASSED");
    Run newer = run(key + " new", j.id, "FAILED");
    run(key + " old", null, "PASSED");
    assertEquals(2L, search(key + " new", null, 20).get("total"));
    assertEquals(1L, search(key + " old", null, 20).get("total"));
    assertEquals(2L, search(key, j.id, 1).get("total"));
    assertEquals(1, ((List<?>) search(key, j.id, 1).get("items")).size());
    j.deleted = true;
    service.jobs().saveAndFlush(j);
    assertEquals(1L, search(key + " old", null, 20).get("total"));
    InspectionJob literal = job(key + "_100%");
    run(key + "_100%", literal.id, "PASSED");
    assertEquals(1L, search("_100%", null, 20).get("total"));
    assertEquals(0L, search(key + " missing", null, 20).get("total"));
  }

  @Test
  void bulkDeleteRemovesDistinctTerminalRecordsOnly() {
    Run first = run("bulk first", null, "PASSED"),
      second = run("bulk second", null, "FAILED"),
      keep = run("bulk keep", null, "SKIPPED");
    assertEquals(2, service.deleteRuns(List.of(second.id, first.id, first.id)));
    assertFalse(service.runs().existsById(first.id));
    assertFalse(service.runs().existsById(second.id));
    assertTrue(service.runs().existsById(keep.id));
  }

  @Test
  void bulkDeleteRollsBackOnActiveOrMissingRecordsAndValidatesInput() {
    Run finished = run("bulk rollback", null, "PASSED"),
      active = run("bulk active", null, "RUNNING");
    assertThrows(IllegalArgumentException.class, () ->
      service.deleteRuns(List.of(finished.id, active.id))
    );
    assertTrue(service.runs().existsById(finished.id));
    assertThrows(NoSuchElementException.class, () ->
      service.deleteRuns(List.of(finished.id, Long.MAX_VALUE))
    );
    assertTrue(service.runs().existsById(finished.id));
    assertThrows(IllegalArgumentException.class, () ->
      service.deleteRuns(List.of())
    );
    assertThrows(IllegalArgumentException.class, () ->
      service.deleteRuns(null)
    );
    assertThrows(IllegalArgumentException.class, () ->
      service.deleteRuns(List.of(-1L))
    );
    assertThrows(IllegalArgumentException.class, () ->
      service.deleteRuns(Collections.nCopies(101, finished.id))
    );
  }
}
