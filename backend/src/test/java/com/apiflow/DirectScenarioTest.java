package com.apiflow;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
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
class DirectScenarioTest {

  @Autowired
  Catalog catalog;

  @Autowired
  RunService service;

  @Autowired
  Definitions definitions;

  @Autowired
  javax.sql.DataSource dataSource;

  @BeforeEach
  void admin() {
    SecurityContextHolder.getContext().setAuthentication(
      UsernamePasswordAuthenticationToken.authenticated(
        "admin",
        "",
        List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
      )
    );
  }

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  Long id(Map<String, Object> d) {
    return Long.valueOf(d.get("id").toString());
  }

  Long project() {
    return id(
      catalog.save(
        null,
        "PROJECT",
        null,
        Map.of("name", "场景直接使用验证", "document", Map.of())
      )
    );
  }

  Long env(Long p) {
    return TestEnvironments.configure(
      catalog,
      p,
      "Test",
      "http://localhost",
      Map.of()
    );
  }

  Map<String, Object> document(String marker) {
    return Map.of(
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
          marker
        )
      )
    );
  }

  @Test
  void saveIsImmediatelyExecutableAndJobUsesLatestSavedSceneWithImmutableRunSnapshots() {
    Long p = project(),
      e = env(p);
    Map<String, Object> scene = catalog.save(
      p,
      "SCENARIO",
      null,
      Map.of("name", "保存即用", "document", document("before"))
    );
    Long sceneId = id(scene);
    assertFalse(scene.containsKey("version"));
    assertTrue(scene.containsKey("revision"));
    Run manual = service.manual(sceneId, Map.of("environmentCode", "Test"));
    assertEquals("QUEUED", manual.status);
    InspectionJob job = service.save(
      null,
      null,
      Map.of(
        "name",
        "直接引用场景",
        "scenarioIds",
        List.of(sceneId),
        "environmentCode",
        "Test",
        "intervalSeconds",
        60
      )
    );
    Run first = service.trigger(job.id, "MANUAL", null, null);
    service.cancel(first.id);
    catalog.save(
      p,
      "SCENARIO",
      sceneId,
      Map.of(
        "name",
        "保存即用",
        "revision",
        scene.get("revision"),
        "document",
        document("after")
      )
    );
    Run second = service.trigger(job.id, "MANUAL", null, null);
    assertTrue(first.snapshot.contains("before"));
    assertFalse(first.snapshot.contains("after"));
    assertTrue(second.snapshot.contains("after"));
    assertEquals(
      sceneId.toString(),
      Json.obj(Json.arr(Json.map(second.snapshot).get("scenarios")).getFirst())
        .get("id")
        .toString()
    );
  }

  @Test
  void migrationRewritesLegacyJobSelectionsAndKeepsHistory() throws Exception {
    Long p = project(),
      e = env(p);
    Long sceneId = id(
      catalog.save(
        p,
        "SCENARIO",
        null,
        Map.of("name", "旧引用迁移", "document", document("current"))
      )
    );
    List<Long> oldIds = new ArrayList<>();
    for (int i = 0; i < 2; i++) {
      Definition old = new Definition();
      old.kind = "SCENARIO_VERSION";
      old.projectId = p;
      old.name = "旧场景副本";
      old.document = Json.write(
        Map.of(
          "sourceId",
          sceneId,
          "steps",
          List.of(Map.of("id", "wait", "type", "WAIT", "durationMs", 0))
        )
      );
      oldIds.add(definitions.saveAndFlush(old).id);
    }
    InspectionJob j = new InspectionJob();
    j.name = "旧 Job";
    j.ownerUsername = "admin";
    j.scenarioIds = Json.write(oldIds);
    j.scenarioEnvironmentsJson = Json.write(
      Map.of(oldIds.get(0).toString(), e, oldIds.get(1).toString(), e)
    );
    j.paramsJson = "{}";
    j.scheduleType = "INTERVAL";
    j.intervalSeconds = 60;
    j = service.jobs().saveAndFlush(j);
    Run history = new Run();
    history.ownerUsername = "admin";
    history.name = "历史记录";
    history.status = "PASSED";
    history.snapshot = Json.write(
      Map.of("legacySceneId", oldIds.getFirst(), "marker", "historic")
    );
    history = service.runs().saveAndFlush(history);
    String original = history.snapshot;
    try (var connection = dataSource.getConnection()) {
      new db.migration.V10__direct_scenario_references().migrate(
        new org.flywaydb.core.api.migration.Context() {
          public java.sql.Connection getConnection() {
            return connection;
          }

          public org.flywaydb.core.api.configuration.Configuration getConfiguration() {
            return null;
          }
        }
      );
    }
    InspectionJob migrated = service.jobs().findById(j.id).orElseThrow();
    assertEquals(
      List.of(sceneId.toString()),
      Json.list(migrated.scenarioIds).stream().map(Object::toString).toList()
    );
    assertEquals(
      e.toString(),
      Json.map(migrated.scenarioEnvironmentsJson)
        .get(sceneId.toString())
        .toString()
    );
    assertEquals(original, service.get(history.id).snapshot);
    assertThrows(NoSuchElementException.class, () ->
      catalog.get(oldIds.getFirst())
    );
  }
}
