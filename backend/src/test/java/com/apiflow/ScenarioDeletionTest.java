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
class ScenarioDeletionTest {

  @Autowired
  Catalog catalog;

  @Autowired
  ProjectService projects;

  @Autowired
  RunService service;

  @Autowired
  Accounts accounts;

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

  Long id(Map<String, Object> row) {
    return ((Number) row.get("id")).longValue();
  }

  Long project() {
    return id(
      catalog.save(
        null,
        "PROJECT",
        null,
        Map.of("name", "delete scenario test", "document", Map.of())
      )
    );
  }

  Long scene(Long p) {
    return id(
      catalog.save(
        p,
        "SCENARIO",
        null,
        Map.of(
          "name",
          "delete me",
          "document",
          Map.of(
            "steps",
            List.of(
              Map.of(
                "id",
                "set",
                "type",
                "SET_VARIABLE",
                "name",
                "marker",
                "value",
                true
              )
            )
          )
        )
      )
    );
  }

  Run run(Long p, Long scene) {
    TestEnvironments.configure(
      catalog,
      p,
      "Test",
      "http://localhost",
      Map.of()
    );
    return service.manual(scene, Map.of("environmentCode", "Test"));
  }

  @Test
  void deletingHidesScenarioAndPreservesHistoricalSnapshot() {
    Long p = project(),
      s = scene(p);
    Run r = run(p, s);
    r.status = "PASSED";
    r = service.runs().saveAndFlush(r);
    String snapshot = r.snapshot;
    projects.deleteScenario(p, s);
    assertFalse(
      catalog
        .listAcrossProjects("SCENARIO", Set.of(p))
        .stream()
        .anyMatch(row -> id(row).equals(s))
    );
    assertThrows(NoSuchElementException.class, () -> catalog.get(s));
    assertThrows(NoSuchElementException.class, () ->
      service.manual(s, Map.of("environmentCode", "Test"))
    );
    assertEquals(snapshot, service.get(r.id).snapshot);
    assertThrows(NoSuchElementException.class, () ->
      projects.deleteScenario(p, s)
    );
  }

  @Test
  void pausedJobBlocksDeletionUntilRemoved() {
    Long p = project(),
      s = scene(p);
    TestEnvironments.configure(
      catalog,
      p,
      "Test",
      "http://localhost",
      Map.of()
    );
    InspectionJob job = service.save(
      null,
      null,
      Map.of(
        "name",
        "paused reference",
        "scenarioIds",
        List.of(s),
        "environmentCode",
        "Test",
        "scheduleType",
        "INTERVAL",
        "intervalSeconds",
        300,
        "enabled",
        false
      )
    );
    assertThrows(IllegalArgumentException.class, () ->
      projects.deleteScenario(p, s)
    );
    assertNotNull(catalog.get(s));
    service.deleteJob(job.id);
    projects.deleteScenario(p, s);
    assertThrows(NoSuchElementException.class, () -> catalog.get(s));
  }

  @Test
  void queuedAndRunningTasksBlockDeletion() {
    Long p = project(),
      s = scene(p);
    Run r = run(p, s);
    assertThrows(IllegalArgumentException.class, () ->
      projects.deleteScenario(p, s)
    );
    r.status = "RUNNING";
    r = service.runs().saveAndFlush(r);
    assertThrows(IllegalArgumentException.class, () ->
      projects.deleteScenario(p, s)
    );
    r.status = "CANCELLED";
    r = service.runs().saveAndFlush(r);
    projects.deleteScenario(p, s);
  }

  @Test
  void requiresEditorPermissionAndMatchingProject() {
    Long p = project(),
      s = scene(p),
      other = project();
    assertThrows(RuntimeException.class, () ->
      projects.deleteScenario(other, s)
    );
    assertNotNull(catalog.get(s));
    Account viewer = new Account();
    viewer.username = "delete_viewer_" + UUID.randomUUID();
    viewer.passwordHash = "{noop}test-password";
    viewer.role = "VIEWER";
    accounts.saveAndFlush(viewer);
    login(viewer.username);
    assertThrows(
      org.springframework.security.access.AccessDeniedException.class,
      () -> projects.deleteScenario(p, s)
    );
    viewer.role = "EDITOR";
    accounts.saveAndFlush(viewer);
    projects.deleteScenario(p, s);
  }
}
