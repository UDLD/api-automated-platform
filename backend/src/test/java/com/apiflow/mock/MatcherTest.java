package com.apiflow.mock;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class MatcherTest {

  Map<String, Object> endpoint(long id, String path) {
    return Map.of("id", id, "method", "GET", "path", path, "enabled", true);
  }

  Map<String, Object> rule(
    long id,
    long endpoint,
    boolean fallback,
    int priority,
    List<Object> conditions
  ) {
    return Map.of(
      "id",
      id,
      "endpointId",
      endpoint,
      "name",
      "rule" + id,
      "enabled",
      true,
      "isDefault",
      fallback,
      "priority",
      priority,
      "document",
      Map.of("conditions", conditions)
    );
  }

  @Test
  void exactPathWinsOverParameter() {
    var result = Matcher.select(
      List.of(endpoint(1, "/users/{id}"), endpoint(2, "/users/me")),
      List.of(rule(1, 1, true, 0, List.of()), rule(2, 2, true, 0, List.of())),
      new Matcher.Input("GET", "/users/me", Map.of(), Map.of(), null)
    );
    assertEquals(2L, result.endpoint().get("id"));
    assertEquals(2L, result.rule().get("id"));
  }

  @Test
  void conditionsAndDefaultPriority() {
    var c = Map.<String, Object>of(
      "source",
      "QUERY",
      "key",
      "page",
      "operator",
      "EQ",
      "value",
      "1"
    );
    var rules = List.of(
      rule(1, 1, true, 0, List.of()),
      rule(2, 1, false, 100, List.of(c))
    );
    assertEquals(
      2L,
      Matcher.select(
        List.of(endpoint(1, "/users")),
        rules,
        new Matcher.Input("GET", "/users", Map.of("page", "1"), Map.of(), null)
      )
        .rule()
        .get("id")
    );
    assertEquals(
      1L,
      Matcher.select(
        List.of(endpoint(1, "/users")),
        rules,
        new Matcher.Input("GET", "/users", Map.of(), Map.of(), null)
      )
        .rule()
        .get("id")
    );
  }

  @Test
  void jsonPathAndHeaderCase() {
    var in = new Matcher.Input(
      "POST",
      "/",
      Map.of(),
      Map.of("X-Role", "admin"),
      Map.of("user", Map.of("id", 42))
    );
    assertTrue(
      Matcher.condition(
        Map.of(
          "source",
          "BODY",
          "key",
          "$.user.id",
          "operator",
          "EQ",
          "value",
          42
        ),
        in,
        Map.of()
      )
    );
    assertTrue(
      Matcher.condition(
        Map.of(
          "source",
          "HEADER",
          "key",
          "x-role",
          "operator",
          "EQ",
          "value",
          "admin"
        ),
        in,
        Map.of()
      )
    );
    assertFalse(
      Matcher.condition(
        Map.of("source", "BODY", "key", "$.missing", "operator", "EXISTS"),
        in,
        Map.of()
      )
    );
  }

  @Test
  void redactSecretsAndRejectUnsafeConfiguration() {
    String value = Json.write(
      Matcher.redact(
        Map.of(
          "X-Mock-Key",
          "secret123",
          "Authorization",
          "Bearerabc",
          "body",
          Map.of("password", "hidden")
        )
      )
    );
    assertFalse(value.contains("secret123"));
    assertFalse(value.contains("hidden"));
    assertThrows(IllegalArgumentException.class, () -> Matcher.path("/a/../b"));
    assertThrows(IllegalArgumentException.class, () ->
      Matcher.path("/{id}/{id}")
    );
    assertThrows(IllegalArgumentException.class, () ->
      Matcher.validate(Map.of("headers", Map.of("Content-Length", "99")))
    );
  }

  @Test
  void curlNeverExecutesAndRemovesCredentials() {
    var parsed = Curl.parse(
      "curl 'http://example.com/users?page=1' -H 'Authorization: Bearer secret' --data-raw '{\"password\":\"hidden\"}'"
    );
    assertEquals("POST", parsed.get("method"));
    assertFalse(Json.write(parsed).contains("hidden"));
    assertFalse(Json.write(parsed).contains("Bearer secret"));
    assertThrows(IllegalArgumentException.class, () ->
      Curl.parse("curl http://example.com --data @/etc/passwd")
    );
  }
}
