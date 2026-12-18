package com.apiflow.mock;

import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Pattern;

public final class Matcher {

  public record Input(
    String method,
    String path,
    Map<String, Object> query,
    Map<String, Object> headers,
    Object body
  ) {}

  public record Match(
    Map<String, Object> endpoint,
    Map<String, Object> rule,
    List<Map<String, Object>> diagnostics
  ) {}

  static String path(String value) {
    if (
      !value.startsWith("/") ||
      value.length() > 500 ||
      value.contains("//") ||
      value.contains("?") ||
      value.contains("#") ||
      value.contains("%") ||
      value.contains("\\") ||
      value.contains("*") ||
      value.contains("..")
    ) throw new IllegalArgumentException(
      "路径需以 / 开头，支持整段 {参数}，不支持通配/查询/编码路径"
    );
    Set<String> names = new HashSet<>();
    for (String part : value.split("/")) {
      if (part.contains("{") || part.contains("}")) {
        if (
          !part.matches("\\{[A-Za-z_][A-Za-z0-9_]*}") || !names.add(part)
        ) throw new IllegalArgumentException("路径参数格式错误或名称重复");
      }
    }
    return value.length() > 1 ? value.replaceAll("/+$", "") : value;
  }

  static Map<String, Object> params(String template, String actual) {
    String[] a = template.split("/", -1),
      b = actual.split("/", -1);
    if (a.length != b.length) return null;
    Map<String, Object> values = new LinkedHashMap<>();
    for (int i = 0; i < a.length; i++) {
      if (a[i].startsWith("{")) {
        if (b[i].isEmpty()) return null;
        values.put(a[i].substring(1, a[i].length() - 1), b[i]);
      } else if (!a[i].equals(b[i])) return null;
    }
    return values;
  }

  static void validate(Map<String, Object> doc) {
    List<Object> cs = Json.arr(doc.getOrDefault("conditions", List.of()));
    if (cs.size() > 20) throw new IllegalArgumentException(
      "每条规则最多20个条件"
    );
    for (Object c : cs) {
      var x = Json.obj(c);
      String source = Json.str(x.get("source")),
        key = Json.str(x.get("key")),
        op = Json.str(x.get("operator"));
      if (
        !Set.of("PATH", "QUERY", "HEADER", "BODY").contains(source) ||
        !Set.of("EQ", "NE", "CONTAINS", "EXISTS").contains(op) ||
        key.isBlank() ||
        key.length() > 256
      ) throw new IllegalArgumentException("条件来源、字段或运算符无效");
      if (source.equals("BODY")) try {
        JsonPath.compile(key);
      } catch (Exception e) {
        throw new IllegalArgumentException("Body JSONPath 无效");
      }
    }
    int status = Json.num(doc.get("status"), 200),
      delay = Json.num(doc.get("delayMs"), 0);
    if (
      status < 200 || status > 599 || delay < 0 || delay > 10000
    ) throw new IllegalArgumentException("状态码需200–599，延迟需0–10000ms");
    String body = Json.str(doc.get("body"));
    if (body.length() > 262144) throw new IllegalArgumentException(
      "响应正文最多256KiB字符"
    );
    Map<String, Object> headers = Json.obj(doc.get("headers"));
    String contentType = "application/json";
    for (var h : headers.entrySet()) {
      if (
        !h.getKey().matches("[!#$%&'*+.^_`|~0-9A-Za-z-]+") ||
        Json.str(h.getValue()).contains("\r") ||
        Json.str(h.getValue()).contains("\n") ||
        Set.of(
          "set-cookie",
          "content-security-policy",
          "content-security-policy-report-only",
          "connection",
          "content-length",
          "transfer-encoding",
          "access-control-allow-origin",
          "access-control-allow-credentials"
        ).contains(h.getKey().toLowerCase(Locale.ROOT))
      ) throw new IllegalArgumentException("响应 Header 名称/值或保留字段无效");
      if (h.getKey().equalsIgnoreCase("content-type")) contentType = Json.str(
        h.getValue()
      );
    }
    if (
      contentType.toLowerCase(Locale.ROOT).contains("json") && !body.isEmpty()
    ) try {
      Json.M.readTree(body);
    } catch (Exception e) {
      throw new IllegalArgumentException(
        "JSON 响应正文格式错误；文本响应请设置 Content-Type: text/plain"
      );
    }
  }

  static Match select(
    List<Map<String, Object>> endpoints,
    List<Map<String, Object>> rules,
    Input input
  ) {
    var matching = endpoints
      .stream()
      .filter(
        e ->
          Json.bool(e.get("enabled")) &&
          input.method.equals(e.get("method")) &&
          params(Json.str(e.get("path")), input.path) != null
      )
      .sorted(
        Comparator.<Map<String, Object>>comparingInt(
          e ->
            (int) Json.str(e.get("path"))
              .chars()
              .filter(c -> c == '{')
              .count()
        ).thenComparingLong(e -> ((Number) e.get("id")).longValue())
      )
      .toList();
    if (matching.isEmpty()) return new Match(
      null,
      null,
      List.of(Map.of("reason", "没有匹配的方法/路径接口"))
    );
    var endpoint = matching.getFirst();
    Map<String, Object> pathParams = params(
      Json.str(endpoint.get("path")),
      input.path
    );
    List<Map<String, Object>> diagnostics = new ArrayList<>();
    Map<String, Object> selected = null;
    for (var r : rules
      .stream()
      .filter(x -> Objects.equals(x.get("endpointId"), endpoint.get("id")))
      .sorted(
        Comparator.<Map<String, Object>, Boolean>comparing(x ->
          Json.bool(x.get("isDefault"))
        )
          .thenComparingInt(x -> Json.num(x.get("priority"), 100))
          .thenComparingLong(x -> ((Number) x.get("id")).longValue())
      )
      .toList()) {
      List<String> reasons = new ArrayList<>();
      if (!Json.bool(r.get("enabled"))) reasons.add("规则已停用");
      var doc = Json.obj(r.get("document"));
      for (Object c : Json.arr(doc.getOrDefault("conditions", List.of()))) {
        var condition = Json.obj(c);
        if (!condition(condition, input, pathParams)) reasons.add(
          Json.str(condition.get("source")) +
            " " +
            Json.str(condition.get("key")) +
            " " +
            Json.str(condition.get("operator")) +
            " 不满足"
        );
      }
      boolean matched = reasons.isEmpty();
      diagnostics.add(
        Map.of(
          "ruleId",
          r.get("id"),
          "name",
          r.get("name"),
          "matched",
          matched,
          "selected",
          matched && selected == null,
          "reasons",
          reasons
        )
      );
      if (matched && selected == null) selected = r;
    }
    return new Match(endpoint, selected, diagnostics);
  }

  static boolean condition(
    Map<String, Object> c,
    Input in,
    Map<String, Object> path
  ) {
    String key = Json.str(c.get("key"));
    Object actual = null;
    switch (Json.str(c.get("source"))) {
      case "PATH" -> actual = path.get(key);
      case "QUERY" -> actual = in.query.get(key);
      case "HEADER" -> {
        for (var h : in.headers.entrySet())
          if (h.getKey().equalsIgnoreCase(key)) {
            actual = h.getValue();
            break;
          }
      }
      case "BODY" -> {
        try {
          actual = JsonPath.read(in.body, key);
        } catch (Exception ignored) {}
      }
    }
    String op = Json.str(c.get("operator"));
    if (op.equals("EXISTS")) return actual != null;
    Object expected = c.get("value");
    boolean equal = Objects.equals(actual, expected);
    if (
      actual != null &&
      expected != null &&
      !(actual instanceof Map) &&
      !(actual instanceof List) &&
      !(expected instanceof Map) &&
      !(expected instanceof List)
    ) equal = actual.toString().equals(expected.toString());
    return switch (op) {
      case "EQ" -> equal;
      case "NE" -> !equal;
      case "CONTAINS" -> actual instanceof Collection<?> a
        ? a.contains(expected)
        : actual != null && actual.toString().contains(Json.str(expected));
      default -> false;
    };
  }

  static Object redact(Object value) {
    if (value instanceof Map<?, ?> map) {
      Map<String, Object> out = new LinkedHashMap<>();
      map.forEach((k, v) ->
        out.put(
          k.toString(),
          k
            .toString()
            .toLowerCase(Locale.ROOT)
            .matches(
              ".*(password|secret|token|authorization|cookie|api.?key|mock.?key|credential).*"
            )
            ? "******"
            : redact(v)
        )
      );
      return out;
    }
    if (value instanceof List<?> l) return l
      .stream()
      .map(Matcher::redact)
      .toList();
    if (value instanceof String s) {
      if (s.length() > 4096) s = s.substring(0, 4096) + "…[截断]";
      return s;
    }
    return value;
  }
}
