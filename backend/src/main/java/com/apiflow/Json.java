package com.apiflow;

import com.fasterxml.jackson.databind.*;
import java.util.*;

public final class Json {

  public static final ObjectMapper M =
    new ObjectMapper().findAndRegisterModules();

  public static String write(Object o) {
    try {
      return M.writeValueAsString(o);
    } catch (Exception e) {
      throw new IllegalArgumentException("JSON 编码失败", e);
    }
  }

  @SuppressWarnings("unchecked")
  public static Map<String, Object> map(String s) {
    try {
      return M.readValue(s, LinkedHashMap.class);
    } catch (Exception e) {
      throw new IllegalArgumentException("无效 JSON", e);
    }
  }

  @SuppressWarnings("unchecked")
  public static List<Object> list(String s) {
    try {
      return M.readValue(s, ArrayList.class);
    } catch (Exception e) {
      throw new IllegalArgumentException("无效 JSON 数组", e);
    }
  }

  @SuppressWarnings("unchecked")
  public static Map<String, Object> obj(Object o) {
    return o instanceof Map ? (Map<String, Object>) o : new LinkedHashMap<>();
  }

  @SuppressWarnings("unchecked")
  public static List<Object> arr(Object o) {
    return o instanceof List ? (List<Object>) o : List.of();
  }

  public static String str(Object o) {
    return o == null ? "" : o.toString();
  }

  public static int num(Object o, int fallback) {
    return o == null ? fallback : Integer.parseInt(o.toString());
  }
}
