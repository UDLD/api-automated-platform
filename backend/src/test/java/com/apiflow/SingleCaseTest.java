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
class SingleCaseTest {

  @Autowired
  ApiController controller;

  @Autowired
  Catalog catalog;

  @Autowired
  RunService service;

  @Autowired
  ProjectService projects;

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
        Map.of("name", "single test", "document", Map.of())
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
          "test api",
          "document",
          Map.of("method", "GET", "service", "default", "path", "/status")
        )
      )
    );
  }

  Map<String, Object> document(Long p, Long api) {
    return Map.of(
      "supportedEnvironments",
      List.of("Test"),
      "steps",
      List.of(
        Map.of(
          "id",
          "request",
          "type",
          "HTTP",
          "apiId",
          api,
          "projectId",
          p,
          "overrides",
          Map.of("query", Map.of("tenant", "sample")),
          "assertions",
          List.of(Map.of("source", "STATUS", "operator", "EQ", "expected", 200))
        )
      )
    );
  }

  Map<String, Object> save(Long p, Map<String, Object> doc) {
    return catalog.save(
      p,
      "SIMPLE_CASE",
      null,
      Map.of("name", "single HTTP case", "document", doc)
    );
  }

  @Test
  void validatesExactlyOneEnabledHttpWithoutNestedOrCleanupSteps() {
    Long p = project(),
      a = api(p);
    Map<String, Object> good = document(p, a);
    assertEquals("SIMPLE_CASE", save(p, good).get("kind"));
    for (Object steps : List.of(
      List.of(),
      List.of(Map.of("id", "set", "type", "SET_VARIABLE")),
      List.of(
        Map.of("id", "a", "type", "HTTP", "apiId", a),
        Map.of("id", "b", "type", "HTTP", "apiId", a)
      ),
      List.of(Map.of("id", "a", "type", "HTTP", "apiId", a, "enabled", false)),
      List.of(
        Map.of("id", "a", "type", "HTTP", "apiId", a, "children", List.of())
      )
    )) {
      assertThrows(IllegalArgumentException.class, () ->
        save(p, Map.of("steps", steps))
      );
    }
    Map<String, Object> cleanup = new LinkedHashMap<>(good);
    cleanup.put("finally", List.of(Map.of("id", "cleanup", "type", "WAIT")));
    assertThrows(IllegalArgumentException.class, () -> save(p, cleanup));
  }

  @Test
  void manualRunAndMixedJobFreezeBothCaseTypesAndApiDefinition() {
    Long p = project(),
      foreign = project(),
      a = api(foreign);
    TestEnvironments.configure(
      catalog,
      p,
      "Test",
      "http://localhost",
      Map.of()
    );
    Long foreignEnv = TestEnvironments.configure(
      catalog,
      foreign,
      "Test",
      "http://localhost",
      Map.of("tenant", "foreign")
    );
    Map<String, Object> single = save(p, document(foreign, a));
    Long s = id(single);
    Map<String, Object> scene = catalog.save(
      p,
      "SCENARIO",
      null,
      Map.of(
        "name",
        "mixed scene",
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
    Run manual = service.manual(s, Map.of("environmentCode", "Test"));
    Map<String, Object> snapshot = Json.map(manual.snapshot);
    assertEquals(
      "SIMPLE_CASE",
      Json.obj(Json.arr(snapshot.get("scenarios")).getFirst()).get("kind")
    );
    assertTrue(
      Json.obj(snapshot.get("stepEnvironments")).containsKey(
        foreignEnv.toString()
      )
    );
    assertThrows(IllegalArgumentException.class, () ->
      service.manual(s, Map.of("environmentCode", "Pre"))
    );
    InspectionJob job = service.save(
      null,
      null,
      Map.of(
        "name",
        "mixed job",
        "scenarioIds",
        List.of(s, id(scene)),
        "environmentCode",
        "Test",
        "enabled",
        false
      )
    );
    Run mixed = service.trigger(job.id, "MANUAL", null, null);
    assertEquals(2, mixed.totalCount);
    assertEquals(
      List.of("SIMPLE_CASE", "SCENARIO"),
      Json.arr(Json.map(mixed.snapshot).get("scenarios"))
        .stream()
        .map(v -> Json.obj(v).get("kind"))
        .toList()
    );
    assertEquals(
      single.get("document"),
      catalog.view(catalog.get(s)).get("document")
    );
  }

  @Test
  void referencesProtectApiAndJobProtectsAutomaticallyOwnedCase() {
    Long initialProject = project(),
      apiProject = project(),
      apiId = api(apiProject);
    Map<String, Object> created = save(
      initialProject,
      document(apiProject, apiId)
    );
    Long singleId = id(created);
    assertEquals(apiProject, created.get("projectId"));
    TestEnvironments.configure(
      catalog,
      apiProject,
      "Test",
      "http://localhost",
      Map.of()
    );
    assertThrows(IllegalArgumentException.class, () ->
      projects.deleteApi(apiProject, apiId)
    );
    InspectionJob job = service.save(
      null,
      null,
      Map.of(
        "name",
        "single job",
        "scenarioIds",
        List.of(singleId),
        "environmentCode",
        "Test",
        "enabled",
        false
      )
    );
    assertThrows(IllegalArgumentException.class, () ->
      projects.deleteSimpleCase(apiProject, singleId)
    );
    assertThrows(IllegalArgumentException.class, () ->
      projects.delete(apiProject)
    );
    service.deleteJob(job.id);
    projects.deleteSimpleCase(apiProject, singleId);
    projects.deleteApi(apiProject, apiId);
    assertThrows(NoSuchElementException.class, () ->
      service.manual(singleId, Map.of("environmentCode", "Test"))
    );
  }

  @Test
  void switchingApiMovesCaseToActualApiProjectWithoutTrustingSubmittedProject() {
    Long first = project(),
      second = project(),
      a = api(first),
      b = api(second);
    Map<String, Object> created = save(first, document(first, a));
    Map<String, Object> changed = catalog.save(
      first,
      "SIMPLE_CASE",
      id(created),
      Map.of(
        "name",
        "changed API",
        "revision",
        created.get("revision"),
        "projectId",
        first,
        "document",
        document(first, b)
      )
    );
    assertEquals(second, changed.get("projectId"));
    assertEquals(
      second.toString(),
      Json.str(
        Json.obj(
          Json.arr(Json.obj(changed.get("document")).get("steps")).getFirst()
        ).get("projectId")
      )
    );
    assertEquals(created.get("createdBy"), changed.get("createdBy"));
    assertEquals(created.get("createdAt"), changed.get("createdAt"));
    assertEquals(id(created), id(changed));
    assertTrue(
      catalog.listAcrossProjects("SIMPLE_CASE", Set.of(first)).isEmpty()
    );
    assertEquals(
      1,
      catalog.listAcrossProjects("SIMPLE_CASE", Set.of(second)).size()
    );
  }

  @Test
  void checksGlobalExecutionAndDeletionPermissionsAndRevision() {
    Long p = project(),
      a = api(p);
    Map<String, Object> row = save(p, document(p, a));
    Long s = id(row);
    TestEnvironments.configure(
      catalog,
      p,
      "Test",
      "http://localhost",
      Map.of()
    );
    Account viewer = new Account();
    viewer.username = "single_viewer_" + UUID.randomUUID();
    viewer.role = "VIEWER";
    viewer.passwordHash = "{noop}test-password";
    accounts.saveAndFlush(viewer);
    login(viewer.username);
    assertThrows(
      org.springframework.security.access.AccessDeniedException.class,
      () -> service.manual(s, Map.of("environmentCode", "Test"))
    );
    assertThrows(
      org.springframework.security.access.AccessDeniedException.class,
      () -> projects.deleteSimpleCase(p, s)
    );
    login("admin");
    catalog.save(
      p,
      "SIMPLE_CASE",
      s,
      Map.of(
        "name",
        "changed",
        "revision",
        row.get("revision"),
        "document",
        row.get("document")
      )
    );
    assertThrows(
      org.springframework.dao.OptimisticLockingFailureException.class,
      () ->
        catalog.save(
          p,
          "SIMPLE_CASE",
          s,
          Map.of(
            "name",
            "stale",
            "revision",
            row.get("revision"),
            "document",
            row.get("document")
          )
        )
    );
    assertEquals(
      1,
      catalog.listAcrossProjects("SIMPLE_CASE", Set.of(p)).size()
    );
  }

  @Test
  @SuppressWarnings("unchecked")
  void manualDebugAndReplayAreHiddenButJobRunsRemainVisible() {
    Long p = project(),
      a = api(p);
    TestEnvironments.configure(
      catalog,
      p,
      "Test",
      "http://localhost",
      Map.of()
    );
    Long single = id(save(p, document(p, a)));
    Run manual = service.manual(single, Map.of("environmentCode", "Test"));
    Run replay = service.rerun(manual.id);
    assertTrue(manual.hiddenFromHistory);
    assertTrue(replay.hiddenFromHistory);
    InspectionJob job = service.save(
      null,
      null,
      Map.of(
        "name",
        "visible job",
        "scenarioIds",
        List.of(single),
        "environmentCode",
        "Test",
        "enabled",
        false
      )
    );
    Run jobRun = service.trigger(job.id, "MANUAL", null, null);
    assertFalse(jobRun.hiddenFromHistory);
    Map<String, Object> history = (Map<String, Object>) controller.runs(
      null,
      0,
      100,
      null,
      null,
      null,
      null,
      null,
      null
    );
    List<Map<String, Object>> rows = (List<Map<String, Object>>) history.get(
      "items"
    );
    assertFalse(
      rows
        .stream()
        .anyMatch(row -> id(row).equals(manual.id) || id(row).equals(replay.id))
    );
    assertTrue(rows.stream().anyMatch(row -> id(row).equals(jobRun.id)));
    assertEquals(manual.id, service.get(manual.id).id);
  }

  @Test
  void migrationHidesExistingStandaloneDebugAndReplayOnly() throws Exception {
    try (
      var connection = java.sql.DriverManager.getConnection(
        "jdbc:h2:mem:debug15_" + UUID.randomUUID() + ";MODE=MySQL",
        "sa",
        ""
      );
      var statement = connection.createStatement()
    ) {
      statement.execute(
        "CREATE TABLE job_run(id BIGINT PRIMARY KEY, job_id BIGINT, snapshot LONGTEXT, created_at DATETIME(6))"
      );
      String single = Json.write(
        Map.of("scenarios", List.of(Map.of("kind", "SIMPLE_CASE")))
      );
      String scenario = Json.write(
        Map.of("scenarios", List.of(Map.of("kind", "SCENARIO")))
      );
      try (
        var insert = connection.prepareStatement(
          "INSERT INTO job_run(id,job_id,snapshot) VALUES(?,?,?)"
        )
      ) {
        for (int i = 1; i <= 5; i++) {
          insert.setLong(1, i);
          if (i == 3) insert.setLong(2, 99);
          else insert.setNull(2, java.sql.Types.BIGINT);
          insert.setString(
            3,
            i == 5
              ? Json.write(
                  Map.of(
                    "scenarios",
                    List.of(Map.of("kind", "SIMPLE_CASE")),
                    "job",
                    Map.of("id", 99)
                  )
                )
              : i == 4
                ? scenario
                : single
          );
          insert.addBatch();
        }
        insert.executeBatch();
      }
      new db.migration.V15__single_case_debug_runs().migrate(
        new org.flywaydb.core.api.migration.Context() {
          public java.sql.Connection getConnection() {
            return connection;
          }

          public org.flywaydb.core.api.configuration.Configuration getConfiguration() {
            return null;
          }
        }
      );
      try (
        var rows = statement.executeQuery(
          "SELECT id,hidden_from_history FROM job_run ORDER BY id"
        )
      ) {
        while (rows.next())
          assertEquals(rows.getLong(1) <= 2, rows.getBoolean(2));
      }
    }
  }

  @Test
  @SuppressWarnings("unchecked")
  void searchMatchesCaseNameCurrentApiNameAndPathWithProjectFilter() {
    Long first = project(),
      second = project();
    Map<String, Object> apiA = catalog.save(
      first,
      "API",
      null,
      Map.of(
        "name",
        "Contact Lookup",
        "document",
        Map.of(
          "method",
          "GET",
          "service",
          "default",
          "path",
          "/customers/EMAIL"
        )
      )
    );
    Map<String, Object> apiB = catalog.save(
      second,
      "API",
      null,
      Map.of(
        "name",
        "Orders Search",
        "document",
        Map.of("method", "GET", "service", "default", "path", "/orders/query")
      )
    );
    Long a = id(save(first, document(first, id(apiA)))),
      b = id(save(second, document(second, id(apiB))));
    for (String term : List.of(
      " CONTACT ",
      "/customers/em",
      "contact lookup"
    )) {
      List<Map<String, Object>> rows = (List<
        Map<String, Object>
      >) controller.simpleCases(null, term);
      assertTrue(rows.stream().anyMatch(row -> id(row).equals(a)));
      assertFalse(rows.stream().anyMatch(row -> id(row).equals(b)));
    }
    assertTrue(
      (
        (List<?>) controller.simpleCases(List.of(second.toString()), "Contact")
      ).isEmpty()
    );
    assertEquals(
      2,
      (
        (List<?>) controller.simpleCases(
          List.of(first + "," + second),
          " single HTTP "
        )
      ).size()
    );
    assertEquals(
      2,
      (
        (List<?>) controller.simpleCases(List.of(first + "," + second), " ")
      ).size()
    );
    assertTrue(
      (
        (List<?>) controller.simpleCases(null, "no-match-" + UUID.randomUUID())
      ).isEmpty()
    );
    catalog.save(
      first,
      "API",
      id(apiA),
      Map.of(
        "name",
        "Renamed Contact",
        "revision",
        apiA.get("revision"),
        "document",
        Map.of(
          "method",
          "GET",
          "service",
          "default",
          "path",
          "/new-contact-path"
        )
      )
    );
    assertTrue(
      (
        (List<?>) controller.simpleCases(
          List.of(first.toString()),
          "/customers"
        )
      ).isEmpty()
    );
    assertEquals(
      1,
      (
        (List<?>) controller.simpleCases(
          List.of(first.toString()),
          "/new-contact"
        )
      ).size()
    );
  }
}
