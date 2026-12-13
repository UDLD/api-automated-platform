package com.apiflow;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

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
class AccountAuthenticationTest {

  @Autowired
  AccountAuthentication authentication;

  @Autowired
  EnvironmentAccounts accounts;

  @Autowired
  AccountTokenCaches caches;

  @Autowired
  Catalog catalog;

  @Autowired
  Definitions definitions;

  @Autowired
  RunService service;

  @Autowired
  Engine engine;

  HttpServer server;
  Long project, env, pre, api;
  String base;
  Map<String, Object> account, saved;
  AtomicInteger logins = new AtomicInteger(),
    business = new AtomicInteger();
  AtomicBoolean fail = new AtomicBoolean();
  List<Map<String, Object>> loginBodies = new CopyOnWriteArrayList<>();
  String password = "a\"b\\c+&${account}";

  @BeforeEach
  void setup() throws Exception {
    server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext("/auth", exchange -> {
      logins.incrementAndGet();
      try {
        loginBodies.add(
          Json.map(
            new String(
              exchange.getRequestBody().readAllBytes(),
              java.nio.charset.StandardCharsets.UTF_8
            )
          )
        );
      } catch (Exception ignored) {}
      byte[] bytes = Json.write(
        fail.get()
          ? Map.of("secret", "never-report-this")
          : Map.of(
              "result",
              Map.of(
                "token",
                "private-token-" + logins.get(),
                "other",
                "private-custom-value"
              )
            )
      ).getBytes(java.nio.charset.StandardCharsets.UTF_8);
      exchange.getResponseHeaders().set("Content-Type", "application/json");
      exchange.sendResponseHeaders(fail.get() ? 401 : 200, bytes.length);
      exchange.getResponseBody().write(bytes);
      exchange.close();
    });
    server.createContext("/business", exchange -> {
      business.incrementAndGet();
      byte[] bytes = Json.write(
        Map.of(
          "auth",
          Objects.toString(
            exchange.getRequestHeaders().getFirst("Authorization"),
            "none"
          ),
          "custom",
          Objects.toString(
            exchange.getRequestHeaders().getFirst("X-Session"),
            "none"
          ),
          "echo",
          password
        )
      ).getBytes(java.nio.charset.StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(200, bytes.length);
      exchange.getResponseBody().write(bytes);
      exchange.close();
    });
    server.start();
    base = "http://localhost:" + server.getAddress().getPort();
    project = (
      (Number) catalog
        .save(
          null,
          "PROJECT",
          null,
          Map.of("name", "auth-" + UUID.randomUUID(), "document", Map.of())
        )
        .get("id")
    ).longValue();
    env = definitions
      .findByProjectIdAndKindOrderByIdDesc(project, "ENVIRONMENT")
      .stream()
      .filter(d -> d.environmentCode.equals("Test"))
      .findFirst()
      .orElseThrow()
      .id;
    pre = definitions
      .findByProjectIdAndKindOrderByIdDesc(project, "ENVIRONMENT")
      .stream()
      .filter(d -> d.environmentCode.equals("Pre"))
      .findFirst()
      .orElseThrow()
      .id;
    account = authentication.save(env, null, input("demo", password));
    saved = authentication.snapshot(env, "demo");
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  Map<String, Object> input(String name, String pass) {
    return Map.of(
      "name",
      name,
      "account",
      "user@example.com",
      "password",
      pass,
      "curl",
      "curl --url '" +
        base +
        "/auth' -H 'Content-Type: application/json' --data-raw '{\"account\":\"${account}\",\"password\":\"${password}\"}'",
      "header_mode",
      Map.of(
        "authorization",
        "Bearer $.result.token",
        "X-Session",
        "$.result.other"
      ),
      "expire_time",
      30
    );
  }

  AccountAuthentication.Authentication headers() {
    return authentication.headers(
      saved,
      () -> {},
      System.currentTimeMillis() + 10000
    );
  }

  void cacheExpiresIn(long seconds) {
    var c = caches.findById(saved.get("cacheKey").toString()).orElseThrow();
    c.expiredAt = Instant.now().plusSeconds(seconds);
    c.nextAttemptAt = null;
    caches.saveAndFlush(c);
  }

  @Test
  void cachesEncryptedHeadersAndNeverExposesSecretsInViews() {
    var first = headers();
    assertEquals(
      "Bearer private-token-1",
      first.headers().get("authorization")
    );
    assertEquals(first.headers(), headers().headers());
    assertEquals(1, logins.get());
    assertEquals(password, loginBodies.getFirst().get("password"));
    assertEquals("user@example.com", loginBodies.getFirst().get("account"));
    var entity = accounts
      .findById(((Number) account.get("id")).longValue())
      .orElseThrow();
    assertFalse(entity.configCipher.contains(password));
    var cache = caches.findById(entity.cacheKey).orElseThrow();
    assertFalse(cache.headersCipher.contains("private-token"));
    String view = Json.write(authentication.list(env));
    assertFalse(view.contains(password));
    assertFalse(view.contains("private-token"));
    assertEquals(
      "******",
      Json.obj(authentication.list(env).getFirst().get("current_token")).get(
        "authorization"
      )
    );
  }

  @Test
  void concurrentFirstUseLogsInOnlyOnce() throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(6);
    var ready = new CountDownLatch(6);
    var go = new CountDownLatch(1);
    try {
      List<Future<String>> values = new ArrayList<>();
      for (int i = 0; i < 6; i++) values.add(
        pool.submit(() -> {
          ready.countDown();
          go.await();
          return headers().headers().get("authorization");
        })
      );
      assertTrue(ready.await(3, TimeUnit.SECONDS));
      go.countDown();
      for (var f : values)
        assertEquals("Bearer private-token-1", f.get(10, TimeUnit.SECONDS));
      assertEquals(1, logins.get());
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void earlyRefreshAndFallbackNeverUseExpiredToken() {
    headers();
    cacheExpiresIn(240);
    assertEquals(
      "Bearer private-token-2",
      headers().headers().get("authorization")
    );
    cacheExpiresIn(240);
    fail.set(true);
    var result = headers();
    assertNotNull(result.warning());
    assertEquals(
      "Bearer private-token-2",
      result.headers().get("authorization")
    );
    assertEquals(3, logins.get());
    headers();
    assertEquals(3, logins.get());
    cacheExpiresIn(-1);
    assertThrows(
      AccountAuthentication.AuthenticationFailure.class,
      this::headers
    );
    assertTrue(
      authentication
        .list(env)
        .getFirst()
        .get("last_error")
        .toString()
        .contains("HTTP 401")
    );
  }

  @Test
  void configurationChangeClearsCurrentCacheButOldSnapshotKeepsFrozenCredentials() {
    Map<String, Object> update = new LinkedHashMap<>(
      input("demo", "new-password")
    );
    update.put("version", account.get("version"));
    authentication.save(env, ((Number) account.get("id")).longValue(), update);
    assertEquals(
      "EMPTY",
      authentication.list(env).getFirst().get("token_status")
    );
    headers();
    assertEquals(password, loginBodies.getLast().get("password"));
    saved = authentication.snapshot(env, "demo");
    headers();
    assertEquals("new-password", loginBodies.getLast().get("password"));
    assertEquals(2, logins.get());
  }

  @Test
  void sameNamesInDifferentEnvironmentsHaveIndependentCachesAndMissingNamesFail() {
    assertThrows(IllegalArgumentException.class, () ->
      authentication.snapshot(pre, "demo")
    );
    authentication.save(pre, null, input("demo", "pre-password"));
    headers();
    authentication.headers(
      authentication.snapshot(pre, "demo"),
      () -> {},
      System.currentTimeMillis() + 10000
    );
    assertEquals(2, logins.get());
    assertEquals("pre-password", loginBodies.getLast().get("password"));
  }

  @Test
  void manualTestDoesNotPopulateCacheAndRefreshDoes() {
    var result = authentication.test(
      env,
      ((Number) account.get("id")).longValue()
    );
    assertEquals(true, result.get("ok"));
    assertEquals(
      "EMPTY",
      authentication.list(env).getFirst().get("token_status")
    );
    var refreshed = authentication.refresh(
      env,
      ((Number) account.get("id")).longValue()
    );
    assertEquals("VALID", refreshed.get("token_status"));
    assertEquals(2, logins.get());
  }

  @Test
  void requestInjectionOverridesCaseInsensitivelyRedactsCustomHeadersAndDoesNotRetryBusiness() {
    Engine.Context c = context();
    Map<String, Object> step = Map.of(
      "id",
      "request",
      "type",
      "HTTP",
      "apiId",
      1,
      "environmentId",
      env,
      "accountName",
      "demo"
    );
    var result = engine.execute(Map.of("steps", List.of(step)), c);
    assertEquals("PASSED", result.get("status"));
    assertEquals(1, business.get());
    assertEquals(1, logins.get());
    String report = Json.write(result);
    assertFalse(report.contains("private-token"));
    assertFalse(report.contains("private-custom-value"));
    assertFalse(report.contains(password));
    Map<String, Object> response = Json.obj(c.values.get("response"));
    assertEquals(
      "Bearer private-token-1",
      Json.obj(response.get("body")).get("auth")
    );
    fail.set(true);
    cacheExpiresIn(-1);
    var denied = engine.execute(Map.of("steps", List.of(step)), context());
    assertEquals("FAILED", denied.get("status"));
    assertEquals(1, business.get());
  }

  Engine.Context context() {
    Engine.Context c = new Engine.Context();
    c.values.put("vars", new LinkedHashMap<>());
    c.values.put("env", Map.of());
    c.values.put("services", Map.of("default", base));
    c.apis = Map.of(
      "1",
      Map.of(
        "service",
        "default",
        "method",
        "POST",
        "path",
        "/business",
        "headers",
        Map.of("Authorization", "${vars.undefined}", "x-session", "old")
      )
    );
    c.environments = Map.of(
      env.toString(),
      Map.of(
        "variables",
        Map.of(),
        "services",
        Map.of("default", base),
        "accounts",
        Map.of("demo", saved)
      )
    );
    c.deadline = System.currentTimeMillis() + 15000;
    c.canceled = () -> false;
    c.checkpoint = () -> {};
    c.progress = s -> {};
    return c;
  }

  @Test
  void curlParserRejectsShellFlagsAndFilesAndHandlesQuotes() {
    var r = AuthCurl.parse(
      "curl --url 'http://localhost/auth' \\\n -H 'Content-Type: application/json' --data-raw '{\"password\":\"${password}\"}'"
    );
    assertEquals("POST", r.method());
    assertTrue(r.body().contains("${password}"));
    assertThrows(IllegalArgumentException.class, () ->
      AuthCurl.parse("curl http://localhost --data-binary @/etc/passwd")
    );
    assertThrows(IllegalArgumentException.class, () ->
      AuthCurl.parse("curl http://localhost --insecure")
    );
    assertThrows(IllegalArgumentException.class, () ->
      AuthCurl.parse("curl http://localhost ; echo secret")
    );
  }

  @Test
  void rejectsInvalidExtractionAndUnauthorizedAuthenticationTargets() {
    Map<String, Object> broken = new LinkedHashMap<>(
      input("missing-path", password)
    );
    broken.put("header_mode", Map.of("X-Session", "$.result.missing"));
    authentication.save(env, null, broken);
    assertThrows(AccountAuthentication.AuthenticationFailure.class, () ->
      authentication.headers(
        authentication.snapshot(env, "missing-path"),
        () -> {},
        System.currentTimeMillis() + 10000
      )
    );
    var missing = authentication
      .list(env)
      .stream()
      .filter(a -> a.get("name").equals("missing-path"))
      .findFirst()
      .orElseThrow();
    assertTrue(missing.get("last_error").toString().contains("JSONPath"));
    Map<String, Object> blocked = new LinkedHashMap<>(
      input("blocked", password)
    );
    blocked.put(
      "curl",
      "curl http://127.0.0.1:" + server.getAddress().getPort() + "/auth"
    );
    authentication.save(env, null, blocked);
    int before = logins.get();
    assertThrows(AccountAuthentication.AuthenticationFailure.class, () ->
      authentication.headers(
        authentication.snapshot(env, "blocked"),
        () -> {},
        System.currentTimeMillis() + 10000
      )
    );
    assertEquals(before, logins.get());
  }

  @Test
  void shortLifetimesDoNotRefreshEveryRequestAndScheduledRefreshUsesSameCache() {
    Map<String, Object> shortConfig = new LinkedHashMap<>(
      input("short", password)
    );
    shortConfig.put("expire_time", 2);
    var created = authentication.save(env, null, shortConfig);
    saved = authentication.snapshot(env, "short");
    headers();
    headers();
    assertEquals(1, logins.get());
    cacheExpiresIn(61);
    headers();
    assertEquals(1, logins.get());
    cacheExpiresIn(59);
    assertTrue(
      authentication
        .refreshCandidates()
        .contains(((Number) created.get("id")).longValue())
    );
    authentication.refreshDue(((Number) created.get("id")).longValue());
    assertEquals(2, logins.get());
    headers();
    assertEquals(2, logins.get());
  }

  @Test
  void accountSelectionIsFrozenAndMissingTargetEnvironmentIsRejected() {
    headers();
    Definition e = definitions.findById(env).orElseThrow();
    e.document = Json.write(
      Map.of(
        "services",
        Map.of("default", base),
        "variables",
        Map.of(),
        "secrets",
        Map.of()
      )
    );
    definitions.saveAndFlush(e);
    api = (
      (Number) catalog
        .save(
          project,
          "API",
          null,
          Map.of(
            "name",
            "auth API",
            "document",
            Map.of(
              "method",
              "GET",
              "path",
              "/business",
              "service",
              "default",
              "accountName",
              "demo"
            )
          )
        )
        .get("id")
    ).longValue();
    var testCase = catalog.save(
      project,
      "SIMPLE_CASE",
      null,
      Map.of(
        "name",
        "authenticated",
        "document",
        Map.of(
          "supportedEnvironments",
          List.of("Test", "Pre"),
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
              project
            )
          )
        )
      )
    );
    Run run = service.manual(
      ((Number) testCase.get("id")).longValue(),
      Map.of("environmentCode", "Test")
    );
    assertTrue(run.snapshot.contains("configCipher"));
    assertFalse(run.snapshot.contains(password));
    assertFalse(run.snapshot.contains("private-token"));
    Definition pe = definitions.findById(pre).orElseThrow();
    pe.document = e.document;
    definitions.saveAndFlush(pe);
    assertThrows(IllegalArgumentException.class, () ->
      service.manual(
        ((Number) testCase.get("id")).longValue(),
        Map.of("environmentCode", "Pre")
      )
    );
  }
}
