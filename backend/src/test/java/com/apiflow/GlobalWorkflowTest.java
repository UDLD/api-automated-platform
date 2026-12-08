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
class GlobalWorkflowTest {

  @Autowired
  Catalog catalog;

  @Autowired
  RunService service;

  @Autowired
  ApiController controller;

  @Autowired
  Access access;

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

  Long env(Long project, String name) {
    return TestEnvironments.configure(
      catalog,
      project,
      "Test",
      "http://localhost",
      Map.of("origin", name)
    );
  }

  Long scenario(Long project) {
    return id(
      catalog.save(
        project,
        "SCENARIO",
        null,
        Map.of(
          "name",
          "独立场景",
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
                "origin",
                "value",
                "${env.origin}"
              )
            )
          )
        )
      )
    );
  }

  @SuppressWarnings("unchecked")
  List<Map<String, Object>> rows(Object data) {
    return (List<Map<String, Object>>) data;
  }

  @Test
  void unselectedAndEmptyProjectFiltersShowAllAndMultipleProjectsFormAUnion() {
    Long a = project("多选 A"),
      b = project("多选 B"),
      c = project("排除 C");
    Long sa = scenario(a),
      sb = scenario(b);
    scenario(c);
    for (Long p : List.of(a, b, c))
      catalog.save(
        p,
        "API",
        null,
        Map.of(
          "name",
          "查询接口",
          "document",
          Map.of("method", "GET", "path", "/", "service", "default")
        )
      );
    assertTrue(
      rows(controller.scenarios(null, ""))
        .stream()
        .anyMatch(d -> id(d).equals(sa))
    );
    assertTrue(
      rows(controller.scenarios(List.of(""), ""))
        .stream()
        .anyMatch(d -> id(d).equals(sb))
    );
    List<Map<String, Object>> selected = rows(
      controller.scenarios(List.of(a + "," + b), "")
    );
    assertEquals(2, selected.size());
    assertEquals(
      Set.of(a, b),
      new HashSet<>(
        selected
          .stream()
          .map(d -> Long.valueOf(d.get("projectId").toString()))
          .toList()
      )
    );
    assertEquals(
      2,
      rows(
        controller.apis(null, List.of(a.toString(), b.toString()), "")
      ).size()
    );
    assertTrue(rows(controller.apis(null, List.of(""), "")).size() >= 3);
  }

  @Test
  void jobAndRunHaveNoProjectAndEachSceneGetsItsOwnEnvironment() {
    Long a = project("巡检源 A"),
      b = project("巡检源 B"),
      ea = env(a, "环境 A"),
      eb = env(b, "环境 B"),
      sa = scenario(a),
      sb = scenario(b);
    InspectionJob j = service.save(
      null,
      null,
      Map.of(
        "name",
        "全局混合巡检",
        "scenarioIds",
        List.of(sa, sb),
        "environmentCode",
        "Test",
        "scheduleType",
        "INTERVAL",
        "intervalSeconds",
        60
      )
    );
    assertNull(j.projectId);
    assertNull(j.environmentId);
    Run run = service.trigger(j.id, "MANUAL", null, "mixed");
    assertNull(run.projectId);
    assertEquals("admin", run.ownerUsername);
    List<Object> scenes = Json.arr(Json.map(run.snapshot).get("scenarios"));
    assertEquals(
      ea.toString(),
      Json.obj(scenes.get(0)).get("executionEnvironmentId").toString()
    );
    assertEquals(
      eb.toString(),
      Json.obj(scenes.get(1)).get("executionEnvironmentId").toString()
    );
    assertEquals(
      "环境 A",
      Json.obj(
        Json.obj(Json.obj(scenes.get(0)).get("executionEnvironment")).get(
          "variables"
        )
      ).get("origin")
    );
    assertEquals(
      "环境 B",
      Json.obj(
        Json.obj(Json.obj(scenes.get(1)).get("executionEnvironment")).get(
          "variables"
        )
      ).get("origin")
    );
    assertEquals(run.id, service.trigger(j.id, "MANUAL", null, "mixed").id);
    assertTrue(((List<?>) controller.globalJobs()).size() > 0);
  }

  @Test
  void globalResourcesDoNotBypassOwnershipChecks() {
    InspectionJob job = new InspectionJob();
    job.ownerUsername = "owner";
    Run run = new Run();
    run.ownerUsername = "owner";
    SecurityContextHolder.getContext().setAuthentication(
      UsernamePasswordAuthenticationToken.authenticated(
        "stranger",
        "",
        List.of(new SimpleGrantedAuthority("ROLE_USER"))
      )
    );
    assertThrows(
      org.springframework.security.access.AccessDeniedException.class,
      () -> access.checkJob(job)
    );
    assertThrows(
      org.springframework.security.access.AccessDeniedException.class,
      () -> access.checkRun(run)
    );
  }
}
