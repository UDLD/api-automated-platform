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
class ApiDeletionTest {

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
        Map.of("name", "api delete test", "document", Map.of())
      )
    );
  }

  Long api(Long p) {
    return id(
      catalog.save(
        p,
        "API",
        null,
        Map.of(
          "name",
          "delete api",
          "document",
          Map.of("method", "GET", "service", "default", "path", "/unused")
        )
      )
    );
  }

  Map<String, Object> scene(Long p, Long api) {
    return catalog.save(
      p,
      "SCENARIO",
      null,
      Map.of(
        "name",
        "nested reference",
        "document",
        Map.of(
          "steps",
          List.of(
            Map.of(
              "id",
              "if",
              "type",
              "IF",
              "condition",
              Map.of("operator", "EQ", "left", true, "right", true),
              "then",
              List.of(Map.of("id", "http", "type", "HTTP", "apiId", api))
            )
          )
        )
      )
    );
  }

  @Test
  void deletesUnreferencedApiAndHidesItFromReadsAndUpdates() {
    Long p = project(),
      a = api(p);
    projects.deleteApi(p, a);
    assertFalse(
      catalog
        .listAcrossProjects("API", Set.of(p))
        .stream()
        .anyMatch(row -> id(row).equals(a))
    );
    assertThrows(NoSuchElementException.class, () -> catalog.get(a));
    assertThrows(NoSuchElementException.class, () -> projects.deleteApi(p, a));
    assertThrows(NoSuchElementException.class, () ->
      catalog.save(p, "API", a, Map.of())
    );
  }

  @Test
  void blocksNestedCrossProjectReferenceButAllowsAfterScenarioDeletion() {
    Long p = project(),
      a = api(p),
      other = project();
    Map<String, Object> scene = scene(other, a);
    assertThrows(IllegalArgumentException.class, () ->
      projects.deleteApi(p, a)
    );
    assertNotNull(catalog.get(a));
    projects.deleteScenario(other, id(scene));
    projects.deleteApi(p, a);
    assertThrows(NoSuchElementException.class, () -> catalog.get(a));
  }

  @Test
  void runningSnapshotBlocksDeletionAfterSceneEditedAndHistoryIsPreserved() {
    Long p = project(),
      a = api(p);
    Map<String, Object> scene = scene(p, a);
    TestEnvironments.configure(
      catalog,
      p,
      "Test",
      "http://localhost",
      Map.of()
    );
    Run run = service.manual(id(scene), Map.of("environmentCode", "Test"));
    String snapshot = run.snapshot;
    catalog.save(
      p,
      "SCENARIO",
      id(scene),
      Map.of(
        "name",
        "removed reference",
        "revision",
        scene.get("revision"),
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
    );
    assertThrows(IllegalArgumentException.class, () ->
      projects.deleteApi(p, a)
    );
    run.status = "RUNNING";
    run = service.runs().saveAndFlush(run);
    assertThrows(IllegalArgumentException.class, () ->
      projects.deleteApi(p, a)
    );
    run.status = "PASSED";
    run = service.runs().saveAndFlush(run);
    projects.deleteApi(p, a);
    assertEquals(snapshot, service.get(run.id).snapshot);
  }

  @Test
  void requiresEditPermissionAndMatchingResource() {
    Long p = project(),
      a = api(p),
      other = project();
    assertThrows(IllegalArgumentException.class, () ->
      projects.deleteApi(other, a)
    );
    Long sceneId = id(scene(p, a));
    assertThrows(IllegalArgumentException.class, () ->
      projects.deleteApi(p, sceneId)
    );
    projects.deleteScenario(p, sceneId);
    Account viewer = new Account();
    viewer.username = "api_delete_" + UUID.randomUUID();
    viewer.passwordHash = "{noop}test-password";
    viewer.role = "VIEWER";
    accounts.saveAndFlush(viewer);
    login(viewer.username);
    assertThrows(
      org.springframework.security.access.AccessDeniedException.class,
      () -> projects.deleteApi(p, a)
    );
    viewer.role = "EDITOR";
    accounts.saveAndFlush(viewer);
    projects.deleteApi(p, a);
  }
}
