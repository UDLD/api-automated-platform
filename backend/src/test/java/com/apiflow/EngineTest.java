package com.apiflow;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class EngineTest {

  Engine.Context context() {
    Engine.Context c = new Engine.Context();
    c.values.put("vars", new LinkedHashMap<>());
    c.values.put("env", Map.of("tenant", 123));
    c.deadline = System.currentTimeMillis() + 10000;
    c.canceled = () -> false;
    c.checkpoint = () -> {};
    c.progress = s -> {};
    return c;
  }

  Map<String, Object> execute(String json, Engine.Context c) {
    return new Engine(new TargetPolicy("localhost")).execute(Json.map(json), c);
  }

  @Test
  void preservesTypesAndRejectsUnknownVariables() {
    assertEquals(123, Expression.resolve("${env.tenant}", context().values));
    assertEquals(
      "id-123",
      Expression.resolve("id-${env.tenant}", context().values)
    );
    assertThrows(IllegalArgumentException.class, () ->
      Expression.resolve("${env.missing}", context().values)
    );
  }

  @Test
  void nestedLoopsRestoreOuterScope() {
    var c = context();
    var r = execute(
      """
      {"steps":[{"id":"outer","type":"FOREACH","collection":[1,2],"children":[{"id":"inner","type":"FOREACH","collection":[5],"children":[]},{"id":"set","type":"SET_VARIABLE","name":"last","value":"${loop.item}"}]}]}
      """,
      c
    );
    assertEquals("PASSED", r.get("status"));
    assertEquals(2, Json.obj(c.values.get("vars")).get("last"));
    assertFalse(c.values.containsKey("loop"));
  }

  @Test
  void continueDoesNotHideFailureAndFinallyRuns() {
    var c = context();
    var r = execute(
      """
      {"steps":[{"id":"bad","type":"SET_VARIABLE","name":"a","value":"${vars.missing}","onFailure":"CONTINUE"},{"id":"good","type":"SET_VARIABLE","name":"b","value":1}],"finally":[{"id":"clean","type":"SET_VARIABLE","name":"cleaned","value":true}]}
      """,
      c
    );
    assertEquals("FAILED", r.get("status"));
    assertEquals(true, Json.obj(c.values.get("vars")).get("cleaned"));
    assertEquals(1, Json.obj(c.values.get("vars")).get("b"));
  }

  @Test
  void pollLimitFails() {
    var r = execute(
      """
      {"steps":[{"id":"poll","type":"POLL","children":[],"maxIterations":2,"timeoutMs":100,"intervalMs":0,"until":{"operator":"EQ","left":1,"right":2}}]}
      """,
      context()
    );
    assertEquals("FAILED", r.get("status"));
  }

  @Test
  void cancelStillCleans() {
    var c = context();
    c.canceled = () -> true;
    var r = execute(
      """
      {"steps":[{"id":"wait","type":"WAIT","durationMs":1000}],"finally":[{"id":"clean","type":"SET_VARIABLE","name":"cleaned","value":true}]}
      """,
      c
    );
    assertEquals("CANCELED", r.get("status"));
    assertEquals(true, Json.obj(c.values.get("vars")).get("cleaned"));
  }

  @Test
  void encryptRoundTripAndRejectTampering() throws Exception {
    Secrets s = new Secrets("test-key-with-at-least-32-characters");
    String ciphertext = s.encrypt("a-secret");
    assertFalse(ciphertext.contains("a-secret"));
    assertEquals("a-secret", s.decrypt(ciphertext));
    assertThrows(IllegalStateException.class, () ->
      s.decrypt(ciphertext + "x")
    );
  }

  @Test
  void redactionCoversDerivedValues() {
    var c = context();
    c.sensitive.put("token", "secret-value");
    Object safe = Engine.redact(
      Map.of(
        "Authorization",
        "Bearer secret-value",
        "message",
        "copied secret-value"
      ),
      c
    );
    assertFalse(Json.write(safe).contains("secret-value"));
  }

  @Test
  void validatesIdsAndLimits() {
    assertThrows(IllegalArgumentException.class, () ->
      ScenarioValidator.validate(
        Json.map(
          "{\"steps\":[{\"id\":\"a\",\"type\":\"WAIT\"},{\"id\":\"a\",\"type\":\"WAIT\"}]}"
        )
      )
    );
    assertThrows(IllegalArgumentException.class, () ->
      ScenarioValidator.validate(
        Json.map(
          "{\"steps\":[{\"id\":\"a\",\"type\":\"POLL\",\"maxIterations\":101,\"timeoutMs\":100}]}"
        )
      )
    );
  }

  @Test
  void responseBudgetCancelsSubscription() {
    BoundedBody body = new BoundedBody(3);
    boolean[] canceled = { false };
    body.onSubscribe(
      new java.util.concurrent.Flow.Subscription() {
        public void request(long n) {}

        public void cancel() {
          canceled[0] = true;
        }
      }
    );
    body.onNext(List.of(java.nio.ByteBuffer.wrap(new byte[] { 1, 2, 3, 4 })));
    assertTrue(canceled[0]);
    assertTrue(body.getBody().toCompletableFuture().isCompletedExceptionally());
  }

  @Test
  void redactsSerializedBodiesAndQueryCredentials() {
    var c = context();
    Object safe = Engine.redact(
      Map.of(
        "body",
        "{\"password\":\"private\"}",
        "url",
        "https://example.com?token=private"
      ),
      c
    );
    assertFalse(Json.write(safe).contains("private"));
  }
}
