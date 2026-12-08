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
class FixedEnvironmentTest {

  @Autowired
  Catalog catalog;

  @Autowired
  RunService service;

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
        Map.of("name", name, "document", Map.of())
      )
    );
  }

  Map<String, Object> scene(Long p, List<String> codes) {
    return catalog.save(
      p,
      "SCENARIO",
      null,
      Map.of(
        "name",
        "环境选择场景",
        "document",
        Map.of(
          "supportedEnvironments",
          codes,
          "steps",
          List.of(
            Map.of(
              "id",
              "set",
              "type",
              "SET_VARIABLE",
              "name",
              "tier",
              "value",
              "${env.tier}"
            )
          )
        )
      )
    );
  }

  @Test
  void projectsAlwaysHaveExactlyFourFixedEnvironments() {
    Long p = project("固定环境项目");
    var envs = catalog.list(p, "ENVIRONMENT");
    assertEquals(
      List.of("Test", "Pre", "Pro", "Res"),
      envs
        .stream()
        .map(e -> e.get("code"))
        .toList()
    );
    assertEquals(
      List.of("Test-测试", "Pre-预发", "Pro-生产", "Res-预留"),
      envs
        .stream()
        .map(e -> e.get("name"))
        .toList()
    );
    assertThrows(IllegalArgumentException.class, () ->
      catalog.save(
        p,
        "ENVIRONMENT",
        null,
        Map.of("name", "第五个环境", "document", Map.of())
      )
    );
    Definition test = catalog.environmentForCode(p, "Test");
    assertThrows(IllegalArgumentException.class, () ->
      catalog.save(
        p,
        "ENVIRONMENT",
        test.id,
        Map.of("name", "重命名", "version", test.version, "document", Map.of())
      )
    );
    assertThrows(IllegalArgumentException.class, () ->
      EnvironmentCode.parse("Other")
    );
  }

  @Test
  void scenarioMustSupportSelectedEnvironmentAndSelectionIsRequired() {
    Long p = project("支持环境验证");
    Map<String, Object> saved = scene(p, List.of("Test", "Pre"));
    assertEquals(
      List.of("Test", "Pre"),
      Json.obj(saved.get("document")).get("supportedEnvironments")
    );
    assertThrows(IllegalArgumentException.class, () -> scene(p, List.of()));
    assertThrows(IllegalArgumentException.class, () ->
      service.manual(id(saved), Map.of())
    );
    assertThrows(IllegalArgumentException.class, () ->
      service.manual(id(saved), Map.of("environmentCode", "Pro"))
    );
    Run run = service.manual(id(saved), Map.of("environmentCode", "Pre"));
    assertEquals("Pre", run.environmentCode);
    assertEquals("Pre", Json.map(run.snapshot).get("environmentCode"));
  }

  @Test
  void jobUsesOneCodeAcrossProjectsAndCrossProjectHttpCannotOverrideIt() {
    Long a = project("场景项目"),
      b = project("接口项目");
    Long bTest = TestEnvironments.configure(
        catalog,
        b,
        "Test",
        "http://test-target",
        Map.of("tier", "Test")
      ),
      bPre = TestEnvironments.configure(
        catalog,
        b,
        "Pre",
        "http://pre-target",
        Map.of("tier", "Pre")
      );
    TestEnvironments.configure(
      catalog,
      a,
      "Pre",
      "http://pre-source",
      Map.of("tier", "Pre")
    );
    Long api = id(
      catalog.save(
        b,
        "API",
        null,
        Map.of(
          "name",
          "跨项目接口",
          "document",
          Map.of("service", "default", "method", "GET", "path", "/")
        )
      )
    );
    Long sid = id(
      catalog.save(
        a,
        "SCENARIO",
        null,
        Map.of(
          "name",
          "跨项目预发",
          "document",
          Map.of(
            "supportedEnvironments",
            List.of("Test", "Pre"),
            "steps",
            List.of(
              Map.of(
                "id",
                "http",
                "type",
                "HTTP",
                "apiId",
                api,
                "projectId",
                b,
                "environmentId",
                bTest
              )
            )
          )
        )
      )
    );
    Long second = id(scene(b, List.of("Pre")));
    InspectionJob job = service.save(
      null,
      null,
      Map.of(
        "name",
        "统一预发巡检",
        "environmentCode",
        "Pre",
        "scenarioIds",
        List.of(sid, second),
        "intervalSeconds",
        60
      )
    );
    assertEquals("Pre", job.environmentCode);
    Run run = service.trigger(job.id, "MANUAL", null, null);
    assertEquals("Pre", run.environmentCode);
    var snapshot = Json.map(run.snapshot);
    assertTrue(
      Json.obj(snapshot.get("stepEnvironments")).containsKey(bPre.toString())
    );
    assertFalse(
      Json.obj(snapshot.get("stepEnvironments")).containsKey(bTest.toString())
    );
    for (Object item : Json.arr(snapshot.get("scenarios")))
      assertEquals(
        "Pre",
        Json.obj(Json.obj(item).get("executionEnvironment")).get("code")
      );
  }

  @Test
  void jobsRequireCodeAndAllScenesSupportIt() {
    Long p = project("巡检支持验证"),
      s = id(scene(p, List.of("Test")));
    assertThrows(IllegalArgumentException.class, () ->
      service.save(
        null,
        null,
        Map.of("name", "缺少环境", "scenarioIds", List.of(s))
      )
    );
    assertThrows(IllegalArgumentException.class, () ->
      service.save(
        null,
        null,
        Map.of(
          "name",
          "错误环境",
          "scenarioIds",
          List.of(s),
          "environmentCode",
          "Pro"
        )
      )
    );
  }

  @Test
  void removingEnvironmentSupportBlocksReplayAndCreatesScheduledFailureInsteadOfExecuting() {
    Long p = project("环境停用验证");
    TestEnvironments.configure(
      catalog,
      p,
      "Pre",
      "http://localhost",
      Map.of("tier", "Pre")
    );
    Map<String, Object> saved = scene(p, List.of("Test", "Pre"));
    Long sid = id(saved);
    Run old = service.manual(sid, Map.of("environmentCode", "Pre"));
    service.cancel(old.id);
    InspectionJob j = service.save(
      null,
      null,
      Map.of(
        "name",
        "预发巡检",
        "environmentCode",
        "Pre",
        "scenarioIds",
        List.of(sid),
        "intervalSeconds",
        60,
        "enabled",
        true
      )
    );
    catalog.save(
      p,
      "SCENARIO",
      sid,
      Map.of(
        "name",
        saved.get("name"),
        "revision",
        saved.get("revision"),
        "document",
        Map.of(
          "supportedEnvironments",
          List.of("Test"),
          "steps",
          List.of(Map.of("id", "wait", "type", "WAIT", "durationMs", 0))
        )
      )
    );
    assertThrows(IllegalArgumentException.class, () -> service.rerun(old.id));
    InspectionJob before = service.jobs().findById(j.id).orElseThrow();
    Run failed = service.trigger(j.id, "SCHEDULED", before.nextFireAt, null);
    assertEquals("FAILED", failed.status);
    assertEquals("Pre", failed.environmentCode);
    assertTrue(failed.errorSummary.contains("不支持"));
    assertTrue(
      service
        .jobs()
        .findById(j.id)
        .orElseThrow()
        .nextFireAt.isAfter(before.nextFireAt)
    );
  }
}
