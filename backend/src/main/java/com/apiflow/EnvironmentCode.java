package com.apiflow;

import java.util.*;

public enum EnvironmentCode {
  Test("测试"),
  Pre("预发"),
  Pro("生产"),
  Res("预留");

  private final String title;

  EnvironmentCode(String title) {
    this.title = title;
  }

  public String label() {
    return name() + "-" + title;
  }

  public static EnvironmentCode parse(Object value) {
    if (value != null) for (var code : values())
      if (code.name().equals(value.toString())) return code;
    throw new IllegalArgumentException(
      "请选择 Test、Pre、Pro、Res 中的执行环境"
    );
  }

  public static List<String> supported(Object value) {
    List<Object> values = Json.arr(value);
    if (values.isEmpty()) throw new IllegalArgumentException(
      "场景至少支持一个环境"
    );
    LinkedHashSet<String> codes = new LinkedHashSet<>();
    for (Object item : values) codes.add(parse(item).name());
    return List.copyOf(codes);
  }
}
