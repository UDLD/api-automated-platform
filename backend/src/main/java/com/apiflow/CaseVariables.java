package com.apiflow;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public final class CaseVariables {

  public static void validate(Map<String, Object> doc) {
    if (
      doc.containsKey("variables") && !(doc.get("variables") instanceof Map)
    ) throw new IllegalArgumentException("用例变量必须为 JSON 对象");
    try {
      ZoneId.of(
        Json.str(doc.getOrDefault("variableTimezone", "Asia/Shanghai"))
      );
    } catch (DateTimeException e) {
      throw new IllegalArgumentException(
        "日期时区无效，请使用 Asia/Shanghai、UTC 等 IANA 时区"
      );
    }
    for (String name : Json.obj(doc.get("variables")).keySet())
      if (
        !name.matches("[A-Za-z_][A-Za-z0-9_]*")
      ) throw new IllegalArgumentException(
        "用例变量名称需为字母、数字或下划线，且不能以数字开头：" + name
      );
  }

  public static void initialize(
    Map<String, Object> doc,
    Map<String, Object> context
  ) {
    validate(doc);
    Instant instant = Instant.now();
    var now = instant.atZone(
      ZoneId.of(Json.str(doc.getOrDefault("variableTimezone", "Asia/Shanghai")))
    );
    Map<String, Object> system = new LinkedHashMap<>();
    system.put("date", now.toLocalDate().toString());
    system.put(
      "dateCompact",
      now.format(DateTimeFormatter.ofPattern("yyyyMMdd"))
    );
    system.put(
      "datetime",
      now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
    );
    system.put("year", now.getYear());
    system.put("month", now.getMonthValue());
    system.put("day", now.getDayOfMonth());
    system.put("timestamp", instant.getEpochSecond());
    system.put("timestampMs", instant.toEpochMilli());
    system.put("uuid", UUID.randomUUID().toString());
    system.put("randomInt", ThreadLocalRandom.current().nextInt(1_000_000_000));
    system.put(
      "random6",
      ThreadLocalRandom.current().nextInt(100000, 1_000_000)
    );
    context.put("sys", system);
    Map<String, Object> vars = new LinkedHashMap<>(
      Json.obj(context.get("vars"))
    );
    context.put("vars", vars);
    Json.obj(doc.get("variables")).forEach((name, value) ->
      vars.put(name, Expression.resolve(value, context))
    );
  }
}
