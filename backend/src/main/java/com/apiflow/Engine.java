package com.apiflow;

import com.jayway.jsonpath.JsonPath;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.function.*;
import org.springframework.stereotype.Component;

@Component
public class Engine {

  private final TargetPolicy targets;
  private final AccountAuthentication authentication;
  private final HttpClient client = HttpClient.newBuilder()
    .connectTimeout(Duration.ofSeconds(5))
    .followRedirects(HttpClient.Redirect.NEVER)
    .build();

  public Engine(TargetPolicy targets) {
    this(targets, null);
  }

  @org.springframework.beans.factory.annotation.Autowired
  public Engine(TargetPolicy targets, AccountAuthentication authentication) {
    this.targets = targets;
    this.authentication = authentication;
  }

  public static class Halt extends RuntimeException {

    final String status;

    Halt(String s) {
      super(s);
      status = s;
    }
  }

  public static class Context {

    public Map<String, Object> values = new LinkedHashMap<>();
    public Map<String, Object> apis;
    public Map<String, Object> environments = Map.of();
    public Map<String, Object> authenticationAccounts = Map.of();
    public List<Map<String, Object>> steps = new ArrayList<>();
    public BooleanSupplier canceled;
    public Runnable checkpoint;
    public Consumer<List<Map<String, Object>>> progress;
    public long deadline;
    public int count;
    public boolean failed;
    public boolean cleanup;
    public Map<String, String> sensitive = new HashMap<>();

    void check() {
      if (
        System.currentTimeMillis() > deadline
      ) throw new IllegalStateException("执行超时");
      if (!cleanup && canceled.getAsBoolean()) throw new Halt("CANCELED");
      checkpoint.run();
    }
  }

  public Map<String, Object> execute(Map<String, Object> doc, Context c) {
    String status = "PASSED";
    String error = "";
    try {
      CaseVariables.initialize(doc, c.values);
      walk(Json.arr(doc.get("steps")), c, null, 0);
    } catch (Halt h) {
      status = h.status;
    } catch (Exception e) {
      status = "FAILED";
      error = message(e);
    } finally {
      c.cleanup = true;
      c.deadline = System.currentTimeMillis() + 10000;
      try {
        walk(Json.arr(doc.get("finally")), c, null, 0);
      } catch (Exception e) {
        c.failed = true;
        error = error + " 清理失败: " + message(e);
      }
    }
    if (c.steps.isEmpty() && status.equals("PASSED")) status = "SKIPPED";
    if (c.failed && !status.equals("CANCELED")) status = "FAILED";
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("status", status);
    out.put("error", redact(error, c));
    out.put("steps", c.steps);
    return out;
  }

  private void walk(
    List<Object> steps,
    Context c,
    String parent,
    int iteration
  ) {
    for (Object node : steps) {
      c.check();
      Map<String, Object> s = Json.obj(node);
      if (Boolean.FALSE.equals(s.get("enabled"))) continue;
      if (++c.count > 10000) throw new IllegalArgumentException(
        "动态步骤超过 10000"
      );
      String id = Json.str(s.get("id")),
        type = Json.str(s.get("type"));
      String key = UUID.randomUUID().toString();
      Map<String, Object> record = new LinkedHashMap<>();
      record.put("key", key);
      record.put("parent", parent);
      record.put("id", id);
      record.put("name", s.getOrDefault("name", id));
      record.put("type", type);
      record.put("iteration", iteration);
      record.put("startedAt", Instant.now().toString());
      record.put("status", "RUNNING");
      c.steps.add(record);
      c.progress.accept(c.steps);
      long start = System.currentTimeMillis();
      try {
        switch (type) {
          case "HTTP" -> scopedHttp(s, c, record);
          case "SET_VARIABLE" -> {
            Object value = Expression.resolve(s.get("value"), c.values);
            Json.obj(c.values.get("vars")).put(Json.str(s.get("name")), value);
          }
          case "IF" -> walk(
            Json.arr(
              s.get(
                Expression.condition(Json.obj(s.get("condition")), c.values)
                  ? "then"
                  : "else"
              )
            ),
            c,
            key,
            iteration
          );
          case "FOREACH" -> {
            Object v = Expression.resolve(s.get("collection"), c.values);
            if (
              !(v instanceof List<?> items)
            ) throw new IllegalArgumentException("遍历目标必须为数组");
            if (items.size() > 100) throw new IllegalArgumentException(
              "遍历最多 100 项"
            );
            Object old = c.values.get("loop");
            try {
              for (int i = 0; i < items.size(); i++) {
                Map<String, Object> loop = new LinkedHashMap<>();
                loop.put("item", items.get(i));
                loop.put("index", i);
                loop.put(
                  Json.str(s.getOrDefault("itemName", "item")),
                  items.get(i)
                );
                loop.put(Json.str(s.getOrDefault("indexName", "index")), i);
                c.values.put("loop", loop);
                walk(Json.arr(s.get("children")), c, key, i);
              }
            } finally {
              if (old == null) c.values.remove("loop");
              else c.values.put("loop", old);
            }
          }
          case "POLL" -> {
            int max = Json.num(s.get("maxIterations"), 1);
            long end =
              System.currentTimeMillis() + Json.num(s.get("timeoutMs"), 30000);
            boolean done = false;
            long oldDeadline = c.deadline;
            c.deadline = Math.min(c.deadline, end);
            try {
              for (int i = 0; i < max; i++) {
                c.check();
                walk(Json.arr(s.get("children")), c, key, i);
                if (Expression.condition(Json.obj(s.get("until")), c.values)) {
                  done = true;
                  break;
                }
                if (i + 1 < max) pause(Json.num(s.get("intervalMs"), 1000), c);
              }
            } finally {
              c.deadline = oldDeadline;
            }
            if (!done) throw new IllegalStateException(
              "轮询达到上限，条件未满足"
            );
          }
          case "WAIT" -> pause(Json.num(s.get("durationMs"), 1000), c);
          case "TERMINATE" -> throw new Halt(
            Json.str(s.getOrDefault("result", "PASSED"))
          );
          default -> throw new IllegalArgumentException(
            "未知步骤类型: " + type
          );
        }
        record.put("status", "PASSED");
      } catch (Halt h) {
        record.put("status", h.status);
        throw h;
      } catch (Exception e) {
        record.put("status", "FAILED");
        record.put("error", redact(message(e), c));
        c.failed = true;
        if (
          !"CONTINUE".equals(s.get("onFailure"))
        ) throw new IllegalStateException("步骤 " + id + ": " + message(e), e);
      } finally {
        record.put("durationMs", System.currentTimeMillis() - start);
        record.put("finishedAt", Instant.now().toString());
        c.progress.accept(c.steps);
      }
    }
  }

  private void pause(int ms, Context c) throws InterruptedException {
    long end = System.currentTimeMillis() + Math.max(0, Math.min(ms, 60000));
    while (System.currentTimeMillis() < end) {
      c.check();
      Thread.sleep(
        Math.max(1, Math.min(100, end - System.currentTimeMillis()))
      );
    }
  }

  private void scopedHttp(
    Map<String, Object> step,
    Context c,
    Map<String, Object> record
  ) throws Exception {
    Object oldEnv = c.values.get("env"),
      oldServices = c.values.get("services");
    Map<String, Object> oldAccounts = c.authenticationAccounts;
    if (step.containsKey("environmentId")) {
      Map<String, Object> target = Json.obj(
        c.environments.get(Json.str(step.get("environmentId")))
      );
      if (target.isEmpty()) throw new IllegalArgumentException(
        "步骤执行环境不存在"
      );
      c.values.put("env", target.get("variables"));
      c.values.put("services", target.get("services"));
      c.authenticationAccounts = Json.obj(target.get("accounts"));
      record.put("environmentId", step.get("environmentId"));
    }
    record.put("projectId", step.get("projectId"));
    record.put("apiId", step.getOrDefault("apiId", step.get("apiVersionId")));
    try {
      http(step, c, record);
    } finally {
      c.values.put("env", oldEnv);
      c.values.put("services", oldServices);
      c.authenticationAccounts = oldAccounts;
    }
  }

  private void http(
    Map<String, Object> s,
    Context c,
    Map<String, Object> record
  ) throws Exception {
    Map<String, Object> api = Json.obj(
      c.apis.get(Json.str(s.getOrDefault("apiId", s.get("apiVersionId"))))
    );
    if (api.isEmpty()) throw new IllegalArgumentException("接口不存在");
    Map<String, Object> template = new LinkedHashMap<>(api);
    Map<String, Object> overrides = Json.obj(s.get("overrides"));
    overrides.forEach((k, v) -> {
      if (v instanceof Map<?, ?>) {
        Map<String, Object> merged = new LinkedHashMap<>(
          Json.obj(template.get(k))
        );
        merged.putAll(Json.obj(v));
        template.put(k, merged);
      } else template.put(k, v);
    });
    String accountName = Json.str(
      s.containsKey("accountName")
        ? s.get("accountName")
        : api.get("accountName")
    );
    template.remove("accountName");
    Map<String, String> authHeaders = Map.of();
    if (!accountName.isBlank()) {
      Map<String, Object> saved = Json.obj(
        c.authenticationAccounts.get(accountName)
      );
      if (
        saved.isEmpty() || authentication == null
      ) throw new IllegalArgumentException(
        "当前接口环境缺少 Account：" + accountName
      );
      var auth = authentication.headers(saved, c::check, c.deadline);
      authHeaders = auth.headers();
      for (String sensitive : auth.sensitive())
        if (!sensitive.isBlank()) c.sensitive.put(
          "account-" + c.sensitive.size(),
          sensitive
        );
      if (auth.warning() != null) record.put(
        "authenticationWarning",
        auth.warning()
      );
      record.put("accountName", accountName);
      Map<String, Object> remainingHeaders = new LinkedHashMap<>(
        Json.obj(template.get("headers"))
      );
      Set<String> generated = new HashSet<>();
      authHeaders
        .keySet()
        .forEach(k -> generated.add(k.toLowerCase(Locale.ROOT)));
      remainingHeaders
        .keySet()
        .removeIf(k -> generated.contains(k.toLowerCase(Locale.ROOT)));
      template.put("headers", remainingHeaders);
    }
    Map<String, Object> request = Json.obj(
      Expression.resolve(template, c.values)
    );
    Map<String, Object> requestHeaders = new LinkedHashMap<>(
      Json.obj(request.get("headers"))
    );
    requestHeaders.putAll(authHeaders);
    request.put("headers", requestHeaders);
    Map<String, Object> services = Json.obj(c.values.get("services"));
    String base = Json.str(services.get(Json.str(request.get("service"))));
    if (base.isBlank()) throw new IllegalArgumentException(
      "环境未配置服务地址"
    );
    String path = Json.str(request.get("path"));
    if (
      !path.startsWith("/") || path.startsWith("//")
    ) throw new IllegalArgumentException("接口路径必须以单个 / 开头");
    String url = base.replaceAll("/+$", "") + path;
    for (var e : Json.obj(request.get("query")).entrySet())
      url +=
        (url.contains("?") ? "&" : "?") +
        URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) +
        "=" +
        URLEncoder.encode(Json.str(e.getValue()), StandardCharsets.UTF_8);
    URI uri = URI.create(url);
    targets.validate(uri);
    c.check();
    int timeout = Math.max(
      1,
      Math.min(
        Json.num(request.get("timeoutMs"), 10000),
        (int) Math.max(1, c.deadline - System.currentTimeMillis())
      )
    );
    HttpRequest.Builder b = HttpRequest.newBuilder(uri).timeout(
      Duration.ofMillis(timeout)
    );
    Map<String, Object> headers = Json.obj(request.get("headers"));
    headers.forEach((k, v) -> b.header(k, Json.str(v)));
    String body =
      request.get("body") == null
        ? ""
        : request.get("body") instanceof String t
          ? t
          : Json.write(request.get("body"));
    if (
      !body.isEmpty() &&
      headers
        .keySet()
        .stream()
        .noneMatch(k -> k.equalsIgnoreCase("Content-Type"))
    ) b.header("Content-Type", "application/json");
    b.method(
      Json.str(request.getOrDefault("method", "GET")),
      body.isEmpty()
        ? HttpRequest.BodyPublishers.noBody()
        : HttpRequest.BodyPublishers.ofString(body)
    );
    record.put(
      "request",
      redact(
        Map.of(
          "url",
          url,
          "method",
          request.getOrDefault("method", "GET"),
          "headers",
          headers,
          "body",
          body
        ),
        c
      )
    );
    long start = System.currentTimeMillis();
    var future = client.sendAsync(b.build(), info -> new BoundedBody(1048576));
    HttpResponse<byte[]> response;
    try {
      while (true) {
        c.check();
        try {
          response = future.get(
            100,
            java.util.concurrent.TimeUnit.MILLISECONDS
          );
          break;
        } catch (java.util.concurrent.TimeoutException ignored) {}
      }
    } finally {
      if (!future.isDone()) future.cancel(true);
    }
    byte[] bytes = response.body();
    String text = new String(bytes, StandardCharsets.UTF_8);
    Object parsed;
    try {
      parsed = Json.M.readValue(text, Object.class);
    } catch (Exception e) {
      parsed = text;
    }
    long duration = System.currentTimeMillis() - start;
    Map<String, Object> responseMap = new LinkedHashMap<>();
    responseMap.put("status", response.statusCode());
    responseMap.put("headers", response.headers().map());
    responseMap.put("body", parsed);
    responseMap.put("durationMs", duration);
    c.values.put("response", responseMap);
    record.put("response", redact(responseMap, c));
    Map<String, Object> extracts = new LinkedHashMap<>();
    for (Object x : Json.arr(s.get("extract"))) {
      Map<String, Object> e = Json.obj(x);
      Object value = source(e, responseMap);
      String name = Json.str(e.get("name"));
      Json.obj(c.values.get("vars")).put(name, value);
      extracts.put(name, value);
      if (
        value instanceof String && !Json.str(value).isBlank()
      ) c.sensitive.put(name, Json.str(value));
    }
    record.put("response", redact(responseMap, c));
    record.put("extracts", redact(extracts, c));
    List<Object> checks = new ArrayList<>();
    boolean failed = false;
    for (Object x : Json.arr(s.get("assertions"))) {
      Map<String, Object> a = Json.obj(x);
      Object actual = null;
      boolean ok = false;
      String error = "";
      Object expected = Expression.resolve(a.get("expected"), c.values);
      try {
        actual = source(a, responseMap);
        ok = Expression.compare(Json.str(a.get("operator")), actual, expected);
      } catch (Exception e) {
        error = message(e);
      }
      Map<String, Object> check = new LinkedHashMap<>();
      check.put("source", a.get("source"));
      check.put("operator", a.get("operator"));
      check.put("path", a.get("path"));
      check.put("key", a.get("key"));
      check.put("actual", redact(actual, c));
      check.put("expected", redact(expected, c));
      check.put("passed", ok);
      check.put("error", error);
      checks.add(check);
      failed |= !ok;
    }
    record.put("assertions", checks);
    if (failed) throw new IllegalStateException("响应断言失败");
  }

  private Object source(Map<String, Object> spec, Map<String, Object> r) {
    String source = Json.str(spec.getOrDefault("source", "BODY"));
    return switch (source) {
      case "STATUS" -> r.get("status");
      case "DURATION" -> r.get("durationMs");
      case "COOKIE" -> {
        var headers = Json.obj(r.get("headers"));
        String key = Json.str(spec.get("key"));
        Object found = null;
        for (var h : headers.entrySet())
          if (
            h.getKey().equalsIgnoreCase("set-cookie")
          ) for (Object line : Json.arr(h.getValue()))
            for (java.net.HttpCookie cookie : java.net.HttpCookie.parse(
              line.toString()
            ))
              if (cookie.getName().equals(key)) found = cookie.getValue();
        if (found == null) throw new IllegalArgumentException(
          "Cookie 不存在: " + key
        );
        yield found;
      }
      case "HEADER" -> {
        var headers = Json.obj(r.get("headers"));
        var entry = headers
          .entrySet()
          .stream()
          .filter(e -> e.getKey().equalsIgnoreCase(Json.str(spec.get("key"))))
          .findFirst()
          .orElseThrow(() -> new IllegalArgumentException("响应头不存在"));
        yield Json.arr(entry.getValue()).getFirst();
      }
      case "BODY" -> {
        String path = Json.str(spec.getOrDefault("path", "$"));
        try {
          yield JsonPath.read(r.get("body"), path);
        } catch (Exception e) {
          if (spec.containsKey("default")) yield spec.get("default");
          throw new IllegalArgumentException("响应路径不存在: " + path);
        }
      }
      default -> throw new IllegalArgumentException("未知响应来源: " + source);
    };
  }

  public static Object redact(Object value, Context c) {
    if (value instanceof Map<?, ?> m) {
      Map<String, Object> result = new LinkedHashMap<>();
      m.forEach((k, v) ->
        result.put(
          k.toString(),
          k
            .toString()
            .toLowerCase()
            .matches(".*(password|secret|token|authorization|cookie).*")
            ? "******"
            : redact(v, c)
        )
      );
      return result;
    }
    if (value instanceof List<?> l) return l
      .stream()
      .map(v -> redact(v, c))
      .toList();
    if (value instanceof String s) {
      if (s.startsWith("{") || s.startsWith("[")) {
        try {
          return redact(Json.M.readValue(s, Object.class), c);
        } catch (Exception ignored) {}
      }
      s = s.replaceAll(
        "(?i)([?&](?:access_token|token|password|secret|api_key)=)[^&#]*",
        "$1******"
      );
      for (String secret : c.sensitive.values())
        if (!secret.isEmpty()) s = s.replace(secret, "******");
      return s;
    }
    return value;
  }

  private static String message(Exception e) {
    return e.getMessage() == null
      ? e.getClass().getSimpleName()
      : e.getMessage();
  }
}
