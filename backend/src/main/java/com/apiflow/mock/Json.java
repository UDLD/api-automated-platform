package com.apiflow.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;

public final class Json {

  static final ObjectMapper M = new ObjectMapper();

  static String write(Object value) {
    try {
      return M.writeValueAsString(value);
    } catch (Exception e) {
      throw new IllegalArgumentException("JSON 编码失败");
    }
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> map(String value) {
    try {
      return M.readValue(value, LinkedHashMap.class);
    } catch (Exception e) {
      throw new IllegalArgumentException("需要有效 JSON 对象");
    }
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> obj(Object v) {
    if (v == null) return new LinkedHashMap<>();
    if (!(v instanceof Map)) throw new IllegalArgumentException(
      "需要 JSON 对象"
    );
    return (Map<String, Object>) v;
  }

  @SuppressWarnings("unchecked")
  static List<Object> arr(Object v) {
    if (!(v instanceof List)) throw new IllegalArgumentException(
      "匹配条件必须为数组"
    );
    return (List<Object>) v;
  }

  static String str(Object v) {
    return v == null ? "" : v.toString();
  }

  static int num(Object v, int fallback) {
    try {
      return v == null ? fallback : Integer.parseInt(v.toString());
    } catch (Exception e) {
      throw new IllegalArgumentException("需要整数");
    }
  }

  static boolean bool(Object v) {
    return Boolean.TRUE.equals(v);
  }
}
