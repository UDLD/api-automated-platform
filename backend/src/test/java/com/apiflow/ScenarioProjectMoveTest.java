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
class ScenarioProjectMoveTest {

  @Autowired
  Catalog catalog;

  @Autowired
  RunService service;

  @Autowired
  Accounts accounts;

  @Autowired
  Definitions definitions;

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

  Long project(String name) {
    return id(
      catalog.save(
        null,
        "PROJECT",
        null,
        Map.of(
          "name",
          name,
          "document",
          Map.of("variables", Map.of("origin", name))
        )
      )
    );
  }

  Map<String, Object> scene(Long project) {
    return catalog.save(
      project,
      "SCENARIO",
      null,
      Map.of(
        "name",
        "move scene",
        "document",
        Map.of(
          "supportedEnvironments",
          List.of("Test", "Pre"),
          "steps",
          List.of(
            Map.of(
              "id",
              "set",
              "type",
              "SET_VARIABLE",
              "name",
              "origin",
              "value",
              "marker"
            )
          )
        )
      )
    );
  }

  Map<String, Object> moveInput(Map<String, Object> row, Long target) {
    return Map.of(
      "name",
      row.get("name"),
      "revision",
      row.get("revision"),
      "document",
      row.get("document"),
      "projectId",
      target
    );
  }

  @Test
  void moveKeepsIdentityAndJobReferencesButNewRunsUseTargetProject() {
    Long source = project("source"),
      target = project("target");
    TestEnvironments.configure(
      catalog,
      source,
      "Test",
      "http://localhost",
      Map.of("origin", "source")
    );
    TestEnvironments.configure(
      catalog,
      target,
      "Test",
      "http://localhost",
      Map.of("origin", "target")
    );
    Map<String, Object> row = scene(source);
    Long s = id(row);
    InspectionJob job = service.save(
      null,
      null,
      Map.of(
        "name",
        "move job",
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
    Run previous = service.manual(s, Map.of("environmentCode", "Test"));
    String oldSnapshot = previous.snapshot;
    Map<String, Object> moved = catalog.save(
      source,
      "SCENARIO",
      s,
      moveInput(row, target)
    );
    assertEquals(s, id(moved));
    assertEquals(target, moved.get("projectId"));
    assertEquals(row.get("createdBy"), moved.get("createdBy"));
    assertEquals(row.get("createdAt"), moved.get("createdAt"));
    assertEquals(row.get("document"), moved.get("document"));
    assertTrue(
      catalog.listAcrossProjects("SCENARIO", Set.of(source)).isEmpty()
    );
    assertTrue(
      catalog
        .listAcrossProjects("SCENARIO", Set.of(target))
        .stream()
        .anyMatch(r -> id(r).equals(s))
    );
    assertEquals(oldSnapshot, service.get(previous.id).snapshot);
    Run next = service.trigger(job.id, "MANUAL", null, null);
    Map<String, Object> snap = Json.map(next.snapshot);
    Map<String, Object> latest = Json.obj(
      Json.arr(snap.get("scenarios")).getFirst()
    );
    assertEquals(target.toString(), latest.get("projectId").toString());
    assertEquals(
      "target",
      Json.obj(latest.get("projectVariables")).get("origin")
    );
    assertEquals(
      "target",
      Json.obj(
        Json.obj(latest.get("executionEnvironment")).get("variables")
      ).get("origin")
    );
    assertEquals(
      List.of(s),
      Json.list(service.jobs().findById(job.id).orElseThrow().scenarioIds)
        .stream()
        .map(v -> Long.valueOf(v.toString()))
        .toList()
    );
  }

  @Test
  void movePreservesCrossProjectApiReferences() {
    Long source = project("source http"),
      target = project("target http");
    Map<String, Object> api = catalog.save(
      source,
      "API",
      null,
      Map.of(
        "name",
        "source api",
        "document",
        Map.of("method", "GET", "service", "default", "path", "/unused")
      )
    );
    Map<String, Object> row = catalog.save(
      source,
      "SCENARIO",
      null,
      Map.of(
        "name",
        "HTTP scene",
        "document",
        Map.of(
          "steps",
          List.of(
            Map.of(
              "id",
              "http",
              "type",
              "HTTP",
              "apiId",
              id(api),
              "projectId",
              source
            )
          )
        )
      )
    );
    Map<String, Object> moved = catalog.save(
      source,
      "SCENARIO",
      id(row),
      moveInput(row, target)
    );
    assertEquals(row.get("document"), moved.get("document"));
    assertEquals(source, catalog.get(id(api)).projectId);
  }

  @Test
  void rejectsInvalidTargetsWrongSourceStaleRevisionAndViewer() {
    Long source = project("original"),
      target = project("target");
    Map<String, Object> row = scene(source);
    Long s = id(row);
    assertThrows(IllegalArgumentException.class, () ->
      catalog.save(target, "SCENARIO", s, moveInput(row, target))
    );
    assertThrows(NoSuchElementException.class, () ->
      catalog.save(source, "SCENARIO", s, moveInput(row, 999999999L))
    );
    assertThrows(IllegalArgumentException.class, () ->
      catalog.save(source, "SCENARIO", s, moveInput(row, s))
    );
    Definition deleted = definitions.findById(target).orElseThrow();
    deleted.deleted = true;
    definitions.saveAndFlush(deleted);
    assertThrows(NoSuchElementException.class, () ->
      catalog.save(source, "SCENARIO", s, moveInput(row, target))
    );
    Account viewer = new Account();
    viewer.username = "move_viewer_" + UUID.randomUUID();
    viewer.role = "VIEWER";
    viewer.passwordHash = "{noop}test-password";
    accounts.saveAndFlush(viewer);
    login(viewer.username);
    assertThrows(
      org.springframework.security.access.AccessDeniedException.class,
      () -> catalog.save(source, "SCENARIO", s, moveInput(row, source))
    );
    viewer.role = "EDITOR";
    accounts.saveAndFlush(viewer);
    Map<String, Object> changed = catalog.save(
      source,
      "SCENARIO",
      s,
      moveInput(row, source)
    );
    assertThrows(
      org.springframework.dao.OptimisticLockingFailureException.class,
      () -> catalog.save(source, "SCENARIO", s, moveInput(row, source))
    );
    assertEquals(source, changed.get("projectId"));
  }
}
