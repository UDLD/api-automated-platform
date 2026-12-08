package com.apiflow;

import com.jayway.jsonpath.JsonPath;
import java.util.*;
import java.util.regex.*;

public class Expression {

  private static final Pattern TOKEN = Pattern.compile("\\$\\{([^}]+)}");

  public static Object resolve(Object value, Map<String, Object> ctx) {
    if (value instanceof Map<?, ?> m) {
      Map<String, Object> out = new LinkedHashMap<>();
      m.forEach((k, v) -> out.put(k.toString(), resolve(v, ctx)));
      return out;
    }
    if (value instanceof List<?> l) return l
      .stream()
      .map(v -> resolve(v, ctx))
      .toList();
    if (!(value instanceof String s)) return value;
    Matcher match = TOKEN.matcher(s);
    if (match.matches()) return lookup(match.group(1), ctx);
    StringBuilder b = new StringBuilder();
    while (match.find())
      match.appendReplacement(
        b,
        Matcher.quoteReplacement(Json.str(lookup(match.group(1), ctx)))
      );
    match.appendTail(b);
    return b.toString();
  }

  public static Object lookup(String path, Map<String, Object> ctx) {
    try {
      return JsonPath.read(ctx, "$." + path);
    } catch (Exception e) {
      throw new IllegalArgumentException("未定义变量: " + path);
    }
  }

  public static boolean condition(
    Map<String, Object> c,
    Map<String, Object> ctx
  ) {
    String op = Json.str(c.get("operator"));
    if (op.equals("AND")) return Json.arr(c.get("conditions"))
      .stream()
      .allMatch(x -> condition(Json.obj(x), ctx));
    if (op.equals("OR")) return Json.arr(c.get("conditions"))
      .stream()
      .anyMatch(x -> condition(Json.obj(x), ctx));
    if (op.equals("NOT")) return !condition(Json.obj(c.get("condition")), ctx);
    Object left;
    try {
      left = resolve(c.get("left"), ctx);
    } catch (IllegalArgumentException e) {
      if (op.equals("EXISTS")) return false;
      throw e;
    }
    return compare(op, left, resolve(c.get("right"), ctx));
  }

  public static boolean compare(String op, Object left, Object right) {
    return switch (op) {
      case "SCHEMA" -> SchemaCheck.matches(left, right);
      case "EXISTS" -> left != null;
      case "EMPTY" -> left == null ||
        (left instanceof String s && s.isEmpty()) ||
        (left instanceof Collection<?> l && l.isEmpty()) ||
        (left instanceof Map<?, ?> m && m.isEmpty());
      case "EQ" -> Objects.equals(left, right) ||
        (left instanceof Number &&
          right instanceof Number &&
          number(left) == number(right));
      case "NE" -> !compare("EQ", left, right);
      case "GT" -> number(left) > number(right);
      case "GTE" -> number(left) >= number(right);
      case "LT" -> number(left) < number(right);
      case "LTE" -> number(left) <= number(right);
      case "CONTAINS" -> left instanceof Collection<?> a
        ? a.contains(right)
        : left != null && left.toString().contains(Json.str(right));
      case "LENGTH_EQ" -> (left instanceof Collection<?> l
        ? l.size()
        : left instanceof Map<?, ?> m
          ? m.size()
          : Json.str(left).length()) == number(right);
      default -> throw new IllegalArgumentException("不支持的操作符: " + op);
    };
  }

  private static double number(Object o) {
    try {
      return Double.parseDouble(Json.str(o));
    } catch (Exception e) {
      throw new IllegalArgumentException("数值比较需要数字");
    }
  }
}
