package com.apiflow.mock;

import static org.junit.jupiter.api.Assertions.*;

import java.net.*;
import java.net.http.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

@SpringBootTest(
  webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
  properties = {
    "spring.datasource.url=jdbc:h2:mem:integratedmock;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "platform.password=test-password",
    "platform.secret-key=test-encryption-key-with-more-than-32-characters",
    "platform.allowed-hosts=localhost",
    "platform.worker-enabled=false",
  }
)
class MockIntegrationTest {

  @Autowired
  MockStore store;

  @Autowired
  JdbcTemplate db;

  @LocalServerPort
  int port;

  HttpClient client;

  @BeforeEach
  void setup() {
    client = HttpClient.newBuilder()
      .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
      .build();
  }

  HttpResponse<String> request(
    String path,
    String method,
    String body,
    Map<String, String> headers
  ) throws Exception {
    var b = HttpRequest.newBuilder(
      URI.create("http://127.0.0.1:" + port + path)
    );
    headers.forEach(b::header);
    b.method(
      method,
      body == null
        ? HttpRequest.BodyPublishers.noBody()
        : HttpRequest.BodyPublishers.ofString(body)
    );
    return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  void login(String user) throws Exception {
    var csrf = Json.map(request("/api/v1/csrf", "GET", null, Map.of()).body());
    assertEquals(
      200,
      request(
        "/api/v1/login",
        "POST",
        "username=" + user + "&password=test-password",
        Map.of(
          "Content-Type",
          "application/x-www-form-urlencoded",
          csrf.get("headerName").toString(),
          csrf.get("token").toString()
        )
      ).statusCode()
    );
  }

  HttpResponse<String> write(
    String path,
    String method,
    Object body
  ) throws Exception {
    var csrf = Json.map(request("/api/v1/csrf", "GET", null, Map.of()).body());
    return request(
      path,
      method,
      Json.write(body),
      Map.of(
        "Content-Type",
        "application/json",
        csrf.get("headerName").toString(),
        csrf.get("token").toString()
      )
    );
  }

  Map<String, Object> endpoint(String path) {
    return store.endpoint(
      null,
      Map.of("name", "Mock测试", "method", "GET", "path", path, "enabled", true)
    );
  }

  Map<String, Object> rule(
    long id,
    boolean fallback,
    int status,
    List<Object> conditions
  ) {
    return store.rule(
      null,
      id,
      Map.of(
        "name",
        "response",
        "priority",
        100,
        "enabled",
        true,
        "isDefault",
        fallback,
        "document",
        Map.of(
          "status",
          status,
          "headers",
          Map.of(),
          "body",
          "{\"token\":\"response-secret\",\"ok\":true}",
          "conditions",
          conditions
        )
      )
    );
  }

  long id(Map<String, Object> row) {
    return ((Number) row.get("id")).longValue();
  }

  @Test
  void platformSessionAndRolePermissions() throws Exception {
    assertEquals(
      401,
      request("/api/v1/mock/endpoints", "GET", null, Map.of()).statusCode()
    );
    login("admin");
    assertEquals(
      200,
      request("/api/v1/mock/endpoints", "GET", null, Map.of()).statusCode()
    );
    assertEquals(
      403,
      request(
        "/api/v1/mock/endpoints",
        "POST",
        "{}",
        Map.of("Content-Type", "application/json")
      ).statusCode()
    );
    assertEquals(
      200,
      write(
        "/api/v1/mock/endpoints",
        "POST",
        Map.of(
          "name",
          "auth",
          "method",
          "GET",
          "path",
          "/auth-test",
          "enabled",
          true
        )
      ).statusCode()
    );
    db.update(
      "INSERT INTO platform_account(username,password_hash,role,enabled,version) VALUES(?,?,?,true,0)",
      "mock-viewer",
      "{bcrypt}" + new BCryptPasswordEncoder().encode("test-password"),
      "VIEWER"
    );
    client = HttpClient.newBuilder()
      .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
      .build();
    login("mock-viewer");
    assertEquals(
      200,
      request("/api/v1/mock/logs", "GET", null, Map.of()).statusCode()
    );
    assertEquals(
      403,
      write("/api/v1/mock/endpoints", "POST", Map.of()).statusCode()
    );
    assertEquals(
      200,
      write(
        "/api/v1/mock/preview",
        "POST",
        Map.of("method", "GET", "path", "/auth-test")
      ).statusCode()
    );
    db.update(
      "UPDATE platform_account SET enabled=false WHERE username='mock-viewer'"
    );
    assertEquals(
      403,
      request("/api/v1/mock/endpoints", "GET", null, Map.of()).statusCode()
    );
  }

  @Test
  void anonymousRuntimeConditionsCorsAndMaskedLog() throws Exception {
    var e = endpoint("/public-users/{id}");
    var specific = rule(
      id(e),
      false,
      201,
      List.of(
        Map.of(
          "source",
          "QUERY",
          "key",
          "status",
          "operator",
          "EQ",
          "value",
          "PAID"
        )
      )
    );
    rule(id(e), true, 404, List.of());
    var r = request(
      "/mock-api/public-users/123?status=PAID",
      "GET",
      null,
      Map.of(
        "Origin",
        "http://localhost:3000",
        "Authorization",
        "Bearer request-secret"
      )
    );
    assertEquals(201, r.statusCode());
    assertTrue(r.body().contains("response-secret"));
    assertEquals(
      "*",
      r.headers().firstValue("Access-Control-Allow-Origin").orElse("")
    );
    assertEquals(
      "sandbox",
      r.headers().firstValue("Content-Security-Policy").orElse("")
    );
    assertEquals(
      404,
      request("/mock-api/public-users/123", "GET", null, Map.of()).statusCode()
    );
    assertEquals(
      404,
      request(
        "/mock-api/not-configured",
        "POST",
        "{}",
        Map.of("Content-Type", "application/json")
      ).statusCode()
    );
    assertEquals(
      204,
      request(
        "/mock-api/public-users/123",
        "OPTIONS",
        null,
        Map.of(
          "Origin",
          "http://localhost:3000",
          "Access-Control-Request-Method",
          "GET",
          "Access-Control-Request-Headers",
          "Authorization"
        )
      ).statusCode()
    );
    String log = Json.write(
      store.list("SELECT * FROM mock_request_log WHERE endpoint_id=?", id(e))
    );
    assertFalse(log.contains("request-secret"));
    assertFalse(log.contains("response-secret"));
    assertTrue(log.contains("******"));
    assertTrue(log.contains(specific.get("id").toString()));
    assertEquals(
      413,
      request(
        "/mock-api/public-users/123",
        "POST",
        "a".repeat(65537),
        Map.of("Content-Type", "application/x-www-form-urlencoded")
      ).statusCode()
    );
  }

  @Test
  void noSpacesUniquenessVersionCopyAndCascade() {
    var e = endpoint("/copy-users/{id}");
    var fallback = rule(id(e), true, 200, List.of());
    assertThrows(IllegalArgumentException.class, () ->
      rule(id(e), true, 200, List.of())
    );
    assertThrows(
      org.springframework.dao.DataIntegrityViolationException.class,
      () -> endpoint("/copy-users/{name}")
    );
    var updated = new HashMap<>(e);
    updated.put("name", "updated");
    store.endpoint(id(e), updated);
    assertThrows(
      org.springframework.dao.OptimisticLockingFailureException.class,
      () -> store.endpoint(id(e), updated)
    );
    var copy = store.copyEndpoint(id(e));
    assertFalse((Boolean) copy.get("enabled"));
    assertTrue(
      copy.get("path").toString().startsWith("/copy-users/{id}/copy-")
    );
    assertEquals(
      1L,
      db.queryForObject(
        "SELECT COUNT(*) FROM mock_rule WHERE endpoint_id=?",
        Long.class,
        id(copy)
      )
    );
    store.delete("mock_endpoint", id(e));
    assertThrows(NoSuchElementException.class, () ->
      store.one("mock_rule", id(fallback))
    );
    assertEquals(
      0,
      db
        .queryForList(
          "SELECT * FROM information_schema.tables WHERE table_name='mock_space'"
        )
        .size()
    );
  }
}
