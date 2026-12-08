package com.apiflow;

import java.util.*;

public class ScenarioValidator {

  public static void validate(Map<String, Object> doc) {
    Set<String> ids = new HashSet<>();
    check(Json.arr(doc.get("steps")), ids, 0);
    check(Json.arr(doc.get("finally")), ids, 0);
    if (ids.size() > 500) throw new IllegalArgumentException("最多 500 个步骤");
    if (ids.isEmpty()) throw new IllegalArgumentException("至少配置一个步骤");
  }

  private static void check(List<Object> steps, Set<String> ids, int depth) {
    if (depth > 10) throw new IllegalArgumentException("步骤嵌套最多 10 层");
    for (Object v : steps) {
      Map<String, Object> s = Json.obj(v);
      String id = Json.str(s.get("id"));
      if (id.isBlank() || !ids.add(id)) throw new IllegalArgumentException(
        "步骤 ID 为空或重复: " + id
      );
      String type = Json.str(s.get("type"));
      if (
        !Set.of(
          "HTTP",
          "IF",
          "FOREACH",
          "POLL",
          "SET_VARIABLE",
          "WAIT",
          "TERMINATE"
        ).contains(type)
      ) throw new IllegalArgumentException("无效步骤类型: " + type);
      if (
        type.equals("HTTP") && !s.containsKey("apiId")
      ) throw new IllegalArgumentException("HTTP 步骤必须选择接口");
      if (type.equals("POLL")) {
        int max = Json.num(s.get("maxIterations"), 0),
          timeout = Json.num(s.get("timeoutMs"), 0);
        if (
          max < 1 || max > 100 || timeout < 1 || timeout > 600000
        ) throw new IllegalArgumentException(
          "轮询需设置 1~100 次及最多 600000ms 超时"
        );
      }
      if (
        type.equals("TERMINATE") &&
        !Set.of("PASSED", "FAILED", "SKIPPED").contains(
          Json.str(s.getOrDefault("result", "PASSED"))
        )
      ) throw new IllegalArgumentException("无效终止状态");
      if (
        type.equals("WAIT") &&
        (Json.num(s.get("durationMs"), 0) < 0 ||
          Json.num(s.get("durationMs"), 0) > 60000)
      ) throw new IllegalArgumentException("等待范围为 0~60000ms");
      for (String key : List.of("then", "else", "children"))
        check(Json.arr(s.get(key)), ids, depth + 1);
    }
  }
}
