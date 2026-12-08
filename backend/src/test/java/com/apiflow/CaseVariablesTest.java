package com.apiflow;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class CaseVariablesTest {

  @Test
  void builtinsAreTypedStableAndFreshPerExecution() {
    Map<String, Object> a = new LinkedHashMap<>(),
      b = new LinkedHashMap<>();
    CaseVariables.initialize(Map.of(), a);
    CaseVariables.initialize(Map.of(), b);
    Map<String, Object> sys = Json.obj(a.get("sys"));
    assertTrue(sys.get("date").toString().matches("\\d{4}-\\d{2}-\\d{2}"));
    assertTrue(sys.get("random6") instanceof Integer);
    assertTrue((Integer) sys.get("random6") >= 100000);
    assertEquals(sys.get("uuid"), Expression.resolve("$" + "{sys.uuid}", a));
    assertNotEquals(sys.get("uuid"), Json.obj(b.get("sys")).get("uuid"));
  }

  @Test
  void variablesPreserveTypesAndResolveEarlierReferences() {
    Map<String, Object> context = new LinkedHashMap<>();
    context.put("env", Map.of("tenant", 42));
    Map<String, Object> variables = new LinkedHashMap<>();
    variables.put("tenant", "$" + "{env.tenant}");
    variables.put("email", "tester+" + "$" + "{sys.random6}@example.com");
    variables.put("copy", "$" + "{vars.tenant}");
    CaseVariables.initialize(Map.of("variables", variables), context);
    assertEquals(42, Json.obj(context.get("vars")).get("copy"));
    assertTrue(
      Json.obj(context.get("vars"))
        .get("email")
        .toString()
        .matches("tester\\+\\d{6}@example.com")
    );
  }

  @Test
  void invalidVariablesAndTimezoneAreRejected() {
    assertThrows(IllegalArgumentException.class, () ->
      CaseVariables.validate(Map.of("variables", List.of()))
    );
    assertThrows(IllegalArgumentException.class, () ->
      CaseVariables.validate(Map.of("variables", Map.of("bad.name", 1)))
    );
    assertThrows(IllegalArgumentException.class, () ->
      CaseVariables.validate(Map.of("variableTimezone", "invalid"))
    );
    assertThrows(IllegalArgumentException.class, () ->
      CaseVariables.initialize(
        Map.of("variables", Map.of("self", "$" + "{vars.self}")),
        new LinkedHashMap<>()
      )
    );
  }
}
