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
class ProjectWorkflowTest {

  @Autowired
  Catalog catalog;

  @Autowired
  ProjectService projects;

  @Autowired
  RunService runs;

  @Autowired
  Accounts accounts;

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

  Long id(Map<String, Object> doc) {
    return Long.valueOf(doc.get("id").toString());
  }

  Long project(String name) {
    return id(
      catalog.save(
        null,
        "PROJECT",
        null,
        Map.of("name", name, "document", Map.of("description", "业务项目"))
      )
    );
  }

  Long env(Long p, String base) {
    return TestEnvironments.configure(
      catalog,
      p,
      "Test",
      base,
      Map.of("tenant", base)
    );
  }

  Map<String, Object> api(Long p) {
    return catalog.save(
      p,
      "API",
      null,
      Map.of(
        "name",
        "查询订单",
        "document",
        Map.of("method", "GET", "path", "/orders", "service", "default")
      )
    );
  }

  Map<String, Object> scene(Long api, Long project, Long env) {
    return Map.of(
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
          project,
          "environmentId",
          env
        )
      )
    );
  }

  @Test
  void projectCrudAndDeletionPreservesRunSnapshots() {
    Long p = project("待修改项目");
    Definition old = catalog.get(p);
    catalog.save(
      null,
      "PROJECT",
      p,
      Map.of(
        "name",
        "已修改项目",
        "version",
        old.version,
        "document",
        Map.of("description", "新说明")
      )
    );
    assertEquals("已修改项目", catalog.get(p).name);
    env(p, "http://localhost");
    api(p);
    projects.delete(p);
    assertThrows(NoSuchElementException.class, () -> catalog.get(p));
    assertTrue(
      catalog
        .list(null, "PROJECT")
        .stream()
        .noneMatch(d -> id(d).equals(p))
    );
    assertTrue(catalog.listAllApis(p).isEmpty());
  }

  @Test
  void apiSaveIsImmediatelyUsableAcrossProjectsAndRunsFreezeRequests() {
    Long a = project("场景项目"),
      b = project("接口项目");
    Long ea = env(a, "http://scenario"),
      eb = env(b, "http://target");
    Map<String, Object> api = api(b);
    assertFalse(api.containsKey("version"));
    Long s = id(
      catalog.save(
        a,
        "SCENARIO",
        null,
        Map.of("name", "跨项目", "document", scene(id(api), b, eb))
      )
    );
    Long sv = s;
    Run first = runs.manual(sv, Map.of("environmentCode", "Test"));
    assertEquals(
      "/orders",
      Json.obj(
        Json.obj(Json.map(first.snapshot).get("apis")).get(id(api).toString())
      ).get("path")
    );
    assertTrue(
      Json.obj(Json.map(first.snapshot).get("stepEnvironments")).containsKey(
        eb.toString()
      )
    );
    catalog.save(
      b,
      "API",
      id(api),
      Map.of(
        "name",
        "查询订单",
        "revision",
        api.get("revision"),
        "document",
        Map.of("method", "GET", "service", "default", "path", "/orders/new")
      )
    );
    Run second = runs.manual(sv, Map.of("environmentCode", "Test"));
    assertEquals(
      "/orders/new",
      Json.obj(
        Json.obj(Json.map(second.snapshot).get("apis")).get(id(api).toString())
      ).get("path")
    );
    assertFalse(first.snapshot.contains("/orders/new"));
    assertThrows(IllegalArgumentException.class, () -> projects.delete(b));
  }

  @Test
  void crossProjectUsesSameLogicalEnvironmentAndRequiresExecutionPermission() {
    Long a = project("主项目"),
      b = project("其他项目"),
      ea = env(a, "http://source"),
      eb = env(b, "http://target"),
      api = id(api(b));
    Map<String, Object> saved = catalog.save(
      a,
      "SCENARIO",
      null,
      Map.of(
        "name",
        "跨项目自动环境",
        "document",
        Map.of(
          "steps",
          List.of(
            Map.of("id", "http", "type", "HTTP", "apiId", api, "projectId", b)
          )
        )
      )
    );
    Run run = runs.manual(id(saved), Map.of("environmentCode", "Test"));
    assertTrue(
      Json.obj(Json.map(run.snapshot).get("stepEnvironments")).containsKey(
        eb.toString()
      )
    );
    Account m = new Account();
    m.username = "limited";
    m.role = "VIEWER";
    m.passwordHash="{noop}unused-test-password";accounts.save(m);
    SecurityContextHolder.getContext().setAuthentication(
      UsernamePasswordAuthenticationToken.authenticated(
        "limited",
        "",
        List.of(new SimpleGrantedAuthority("ROLE_USER"))
      )
    );
    assertThrows(
      org.springframework.security.access.AccessDeniedException.class,
      () ->
        catalog.save(
          a,
          "SCENARIO",
          null,
          Map.of("name", "禁止调用", "document", scene(api, b, eb))
        )
    );
  }
}
