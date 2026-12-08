package com.apiflow;

import java.util.*;

/** Returns only immutable graph metadata; never exposes execution environment or request secrets. */
public final class RunFlow {

  public static Map<String, Object> view(String snapshot) {
    List<Map<String, Object>> cases = new ArrayList<>();
    for (Object item : Json.arr(Json.map(snapshot).get("scenarios"))) {
      Map<String, Object> source = Json.obj(item),
        result = new LinkedHashMap<>();
      for (String field : List.of("id", "name", "kind", "projectId"))
        if (source.containsKey(field)) result.put(field, source.get(field));
      Map<String, Object> document = Json.obj(source.get("document"));
      result.put(
        "document",
        Map.of(
          "steps",
          steps(document.get("steps")),
          "finally",
          steps(document.get("finally"))
        )
      );
      cases.add(result);
    }
    return Map.of("cases", cases);
  }

  private static List<Map<String, Object>> steps(Object value) {
    List<Map<String, Object>> output = new ArrayList<>();
    for (Object item : Json.arr(value)) {
      Map<String, Object> source = Json.obj(item),
        target = new LinkedHashMap<>();
      for (String field : List.of(
        "id",
        "type",
        "name",
        "enabled",
        "apiId",
        "durationMs",
        "result",
        "maxIterations"
      ))
        if (source.containsKey(field)) target.put(field, source.get(field));
      if (source.containsKey("condition")) target.put(
        "condition",
        Map.of(
          "operator",
          Json.str(Json.obj(source.get("condition")).get("operator"))
        )
      );
      for (String field : List.of("then", "else", "children"))
        if (source.containsKey(field)) target.put(
          field,
          steps(source.get(field))
        );
      output.add(target);
    }
    return output;
  }
}
