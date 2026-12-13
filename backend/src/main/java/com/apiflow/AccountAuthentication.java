package com.apiflow;

import com.jayway.jsonpath.JsonPath;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountAuthentication {

  private final EnvironmentAccounts accounts;
  private final AccountTokenCaches caches;
  private final Definitions definitions;
  private final Secrets secrets;
  private final TargetPolicy targets;
  private final HttpClient http = HttpClient.newBuilder()
    .connectTimeout(Duration.ofSeconds(5))
    .followRedirects(HttpClient.Redirect.NEVER)
    .build();

  public AccountAuthentication(
    EnvironmentAccounts a,
    AccountTokenCaches t,
    Definitions d,
    Secrets s,
    TargetPolicy p
  ) {
    accounts = a;
    caches = t;
    definitions = d;
    secrets = s;
    targets = p;
  }

  public record Authentication(
    Map<String, String> headers,
    List<String> sensitive,
    String warning
  ) {}

  public void environment(Long project, Long environment) {
    Definition p = definitions
      .findById(project)
      .filter(d -> !d.deleted && d.kind.equals("PROJECT"))
      .orElseThrow();
    definitions
      .findById(environment)
      .filter(
        d ->
          !d.deleted &&
          d.kind.equals("ENVIRONMENT") &&
          Objects.equals(d.projectId, p.id)
      )
      .orElseThrow();
  }

  private EnvironmentAccount owned(Long env, Long id) {
    return accounts
      .findById(id)
      .filter(a -> !a.deleted && a.environmentId.equals(env))
      .orElseThrow();
  }

  public List<Map<String, Object>> list(Long env) {
    return accounts
      .findByEnvironmentIdAndDeletedFalseOrderByIdAsc(env)
      .stream()
      .map(this::view)
      .toList();
  }

  private Map<String, Object> config(EnvironmentAccount a) {
    return Json.map(secrets.decrypt(a.configCipher));
  }

  private Map<String, Object> view(EnvironmentAccount a) {
    Map<String, Object> c = config(a),
      v = new LinkedHashMap<>();
    AccountTokenCache t = caches.findById(a.cacheKey).orElseThrow();
    v.put("id", a.id);
    v.put("environment_id", a.environmentId);
    v.put("name", a.name);
    v.put("version", a.version);
    v.put("account", c.get("account"));
    v.put("password", "******");
    v.put("curl", "");
    v.put("has_curl", true);
    v.put("header_mode", c.get("header_mode"));
    v.put("expire_time", c.get("expire_time"));
    Map<String, String> masked = new LinkedHashMap<>();
    if (t.headersCipher != null) Json.obj(
      Json.map(secrets.decrypt(t.headersCipher)).get("headers")
    ).forEach((k, val) -> masked.put(k, "******"));
    v.put("current_token", masked);
    v.put(
      "refreshed_at",
      t.refreshedAt == null ? null : t.refreshedAt.toString()
    );
    v.put("expired_at", t.expiredAt == null ? null : t.expiredAt.toString());
    v.put("last_error", t.lastError);
    v.put(
      "token_status",
      t.headersCipher == null
        ? "EMPTY"
        : !Instant.now().isBefore(t.expiredAt)
          ? "EXPIRED"
          : due(c, t, Instant.now())
            ? "REFRESH_DUE"
            : "VALID"
    );
    return v;
  }

  @Transactional
  public Map<String, Object> save(
    Long env,
    Long id,
    Map<String, Object> input
  ) {
    String name = Json.str(input.get("name")).trim();
    if (
      name.isEmpty() || name.length() > 120
    ) throw new IllegalArgumentException("Account 名称需为 1~120 字符");
    EnvironmentAccount a =
      id == null
        ? new EnvironmentAccount()
        : accounts
            .locked(id)
            .filter(x -> !x.deleted && x.environmentId.equals(env))
            .orElseThrow();
    if (
      id != null &&
      !Objects.equals(a.version, Long.valueOf(Json.str(input.get("version"))))
    ) throw new org.springframework.dao.OptimisticLockingFailureException(
      "Account 已更新，请刷新"
    );
    var duplicate = accounts.findByEnvironmentIdAndName(env, name);
    if (duplicate.isPresent() && !Objects.equals(duplicate.get().id, a.id)) {
      if (id == null && duplicate.get().deleted) {
        a = accounts.locked(duplicate.get().id).orElseThrow();
        a.deleted = false;
      } else throw new IllegalArgumentException("该环境已存在同名 Account");
    }
    Map<String, Object> old = a.configCipher == null ? Map.of() : config(a),
      c = new LinkedHashMap<>();
    String login = Json.str(input.get("account"));
    if (login.isBlank()) throw new IllegalArgumentException("请填写登录账号");
    String password = Json.str(input.get("password"));
    if (password.isBlank() || password.equals("******")) password = Json.str(
      old.get("password")
    );
    if (password.isEmpty()) throw new IllegalArgumentException(
      "请填写 Account 密码"
    );
    String curl = Json.str(input.get("curl"));
    if (curl.isBlank()) curl = Json.str(old.get("curl"));
    AuthCurl.parse(curl);
    Map<String, Object> modes = Json.obj(input.get("header_mode"));
    validateModes(modes);
    int expiry = Json.num(input.get("expire_time"), 30);
    if (expiry < 1 || expiry > 43200) throw new IllegalArgumentException(
      "Token 有效期需为 1~43200 分钟"
    );
    c.put("account", login);
    c.put("password", password);
    c.put("curl", curl);
    c.put("header_mode", modes);
    c.put("expire_time", expiry);
    a.environmentId = env;
    a.name = name;
    if (!c.equals(old) || a.cacheKey == null) {
      a.configCipher = secrets.encrypt(Json.write(c));
      a.cacheKey = hash(env + ":" + UUID.randomUUID());
      AccountTokenCache cache = new AccountTokenCache();
      cache.cacheKey = a.cacheKey;
      caches.save(cache);
    }
    accounts.saveAndFlush(a);
    return view(a);
  }

  @Transactional
  public void delete(Long env, Long id) {
    EnvironmentAccount a = accounts
      .locked(id)
      .filter(x -> !x.deleted && x.environmentId.equals(env))
      .orElseThrow();
    a.deleted = true;
  }

  public Map<String, Object> snapshot(Long env, String name) {
    EnvironmentAccount a = accounts
      .findByEnvironmentIdAndName(env, name)
      .filter(x -> !x.deleted)
      .orElseThrow(() ->
        new IllegalArgumentException(
          "目标环境 #" + env + " 不存在 Account：" + name
        )
      );
    return snapshot(a);
  }

  private Map<String, Object> snapshot(EnvironmentAccount a) {
    return Map.of(
      "id",
      a.id,
      "environmentId",
      a.environmentId,
      "name",
      a.name,
      "configCipher",
      a.configCipher,
      "cacheKey",
      a.cacheKey
    );
  }

  @Transactional(noRollbackFor = AuthenticationFailure.class)
  public Map<String, Object> refresh(Long env, Long id) {
    EnvironmentAccount a = accounts
      .locked(id)
      .filter(x -> !x.deleted && x.environmentId.equals(env))
      .orElseThrow();
    authentication(
      snapshot(a),
      true,
      () -> {},
      System.currentTimeMillis() + 15000
    );
    return view(a);
  }

  @Transactional
  public Map<String, Object> test(Long env, Long id) {
    EnvironmentAccount a = accounts
      .locked(id)
      .filter(x -> !x.deleted && x.environmentId.equals(env))
      .orElseThrow();
    Authentication result = login(
      config(a),
      () -> {},
      System.currentTimeMillis() + 15000
    );
    Map<String, String> masked = new LinkedHashMap<>();
    result.headers.forEach((k, v) -> masked.put(k, "******"));
    return Map.of("ok", true, "headers", masked);
  }

  public List<Long> refreshCandidates() {
    Instant now = Instant.now();
    return accounts
      .findAll()
      .stream()
      .filter(a -> !a.deleted)
      .filter(a ->
        definitions
          .findById(a.environmentId)
          .filter(d -> !d.deleted)
          .isPresent()
      )
      .filter(a -> {
        var t = caches.findById(a.cacheKey).orElseThrow();
        return (
          t.headersCipher != null &&
          due(config(a), t, now) &&
          (t.nextAttemptAt == null || !now.isBefore(t.nextAttemptAt))
        );
      })
      .limit(100)
      .map(a -> a.id)
      .toList();
  }

  @Transactional(noRollbackFor = AuthenticationFailure.class)
  public void refreshDue(Long id) {
    EnvironmentAccount a = accounts
      .locked(id)
      .filter(x -> !x.deleted)
      .orElseThrow();
    authentication(
      snapshot(a),
      false,
      () -> {},
      System.currentTimeMillis() + 15000
    );
  }

  @Transactional(noRollbackFor = AuthenticationFailure.class)
  public Authentication headers(
    Map<String, Object> saved,
    Runnable checkpoint,
    long deadline
  ) {
    return authentication(saved, false, checkpoint, deadline);
  }

  private Authentication authentication(
    Map<String, Object> saved,
    boolean force,
    Runnable checkpoint,
    long deadline
  ) {
    Long id = Long.valueOf(saved.get("id").toString());
    // The account row serializes all configuration generations of the same account across instances.
    EnvironmentAccount a = accounts
      .locked(id)
      .orElseThrow(() -> new IllegalArgumentException("认证 Account 不存在"));
    if (
      !a.environmentId.toString().equals(saved.get("environmentId").toString())
    ) throw new IllegalArgumentException("认证 Account 环境不匹配");
    String key = Json.str(saved.get("cacheKey"));
    AccountTokenCache cache = caches.findById(key).orElseThrow();
    Map<String, Object> c = Json.map(
      secrets.decrypt(Json.str(saved.get("configCipher")))
    );
    Instant now = Instant.now();
    boolean valid =
      cache.headersCipher != null && now.isBefore(cache.expiredAt);
    if (!force && valid && !due(c, cache, now)) return cached(c, cache, null);
    if (
      !force && cache.nextAttemptAt != null && now.isBefore(cache.nextAttemptAt)
    ) {
      if (valid) return cached(c, cache, cache.lastError);
      throw new IllegalArgumentException("Account 认证失败，请检查配置后重试");
    }
    try {
      Authentication result = login(c, checkpoint, deadline);
      now = Instant.now();
      cache.headersCipher = secrets.encrypt(
        Json.write(
          Map.of("headers", result.headers, "sensitive", result.sensitive)
        )
      );
      cache.refreshedAt = now;
      cache.expiredAt = now.plusSeconds(
        Json.num(c.get("expire_time"), 30) * 60L
      );
      cache.nextAttemptAt = null;
      cache.lastError = null;
      return result;
    } catch (IllegalArgumentException failure) {
      cache.lastError = failure.getMessage();
      cache.nextAttemptAt = Instant.now().plusSeconds(30);
      if (
        !force &&
        cache.headersCipher != null &&
        Instant.now().isBefore(cache.expiredAt)
      ) return cached(c, cache, cache.lastError);
      // Persist safe diagnostics/backoff even though the caller must fail this step.
      throw new AuthenticationFailure(cache.lastError);
    }
  }

  // Do not roll back cache failure diagnostics when a business step cannot authenticate.
  public static class AuthenticationFailure extends IllegalArgumentException {

    public AuthenticationFailure(String message) {
      super(message);
    }
  }

  private Authentication cached(
    Map<String, Object> c,
    AccountTokenCache cache,
    String warning
  ) {
    Map<String, Object> doc = Json.map(secrets.decrypt(cache.headersCipher));
    Map<String, String> headers = new LinkedHashMap<>();
    Json.obj(doc.get("headers")).forEach((k, v) -> headers.put(k, Json.str(v)));
    List<String> values = new ArrayList<>();
    Json.arr(doc.get("sensitive")).forEach(v -> values.add(Json.str(v)));
    values.add(Json.str(c.get("password")));
    return new Authentication(headers, values, warning);
  }

  private boolean due(Map<String, Object> c, AccountTokenCache t, Instant now) {
    long lifetime = Json.num(c.get("expire_time"), 30) * 60L;
    return (
      t.expiredAt != null &&
      !now.isBefore(t.expiredAt.minusSeconds(Math.min(300, lifetime / 2)))
    );
  }

  static void validateModes(Map<String, Object> modes) {
    if (
      modes.isEmpty() || modes.size() > 20
    ) throw new IllegalArgumentException("配置 1~20 个认证 Header 提取规则");
    Set<String> names = new HashSet<>();
    for (var entry : modes.entrySet()) {
      AuthCurl.validateHeader(entry.getKey(), "");
      if (
        !names.add(entry.getKey().toLowerCase(Locale.ROOT))
      ) throw new IllegalArgumentException("认证 Header 名称重复");
      String rule = Json.str(entry.getValue());
      int start = rule.indexOf('$');
      if (start < 0) throw new IllegalArgumentException(
        "Header 规则必须包含 JSONPath，例如 Bearer $.result.token"
      );
      try {
        JsonPath.compile(rule.substring(start));
      } catch (Exception e) {
        throw new IllegalArgumentException("认证 Header JSONPath 无效");
      }
    }
  }

  private Authentication login(
    Map<String, Object> c,
    Runnable checkpoint,
    long deadline
  ) {
    try {
      AuthCurl.Request template = AuthCurl.parse(Json.str(c.get("curl")));
      String login = Json.str(c.get("account")),
        password = Json.str(c.get("password"));
      String url = replace(
        template.url(),
        URLEncoder.encode(login, StandardCharsets.UTF_8),
        URLEncoder.encode(password, StandardCharsets.UTF_8)
      );
      URI uri = URI.create(url);
      try {
        targets.validate(uri);
      } catch (Exception e) {
        throw new IllegalArgumentException(
          "Account 认证目标主机未授权或地址不安全"
        );
      }
      int remaining = (int) Math.max(
        1,
        Math.min(10000, deadline - System.currentTimeMillis())
      );
      if (
        System.currentTimeMillis() >= deadline
      ) throw new IllegalArgumentException("Account 认证超时");
      var builder = HttpRequest.newBuilder(uri).timeout(
        Duration.ofMillis(remaining)
      );
      String contentType = "";
      for (var h : template.headers().entrySet()) {
        String value = replace(h.getValue(), login, password);
        AuthCurl.validateHeader(h.getKey(), value);
        builder.header(h.getKey(), value);
        if (h.getKey().equalsIgnoreCase("content-type")) contentType = value;
      }
      String body = template.body();
      if (
        body != null && contentType.toLowerCase(Locale.ROOT).contains("json")
      ) body = Json.write(
        resolveJson(Json.M.readValue(body, Object.class), login, password)
      );
      else if (
        body != null &&
        contentType
          .toLowerCase(Locale.ROOT)
          .contains("application/x-www-form-urlencoded")
      ) {
        List<String> parts = new ArrayList<>();
        for (String part : body.split("&")) {
          String[] pair = part.split("=", 2);
          String k = URLDecoder.decode(pair[0], StandardCharsets.UTF_8);
          String v = URLDecoder.decode(
            pair.length == 2 ? pair[1] : "",
            StandardCharsets.UTF_8
          );
          parts.add(
            URLEncoder.encode(
              replace(k, login, password),
              StandardCharsets.UTF_8
            ) +
              "=" +
              URLEncoder.encode(
                replace(v, login, password),
                StandardCharsets.UTF_8
              )
          );
        }
        body = String.join("&", parts);
      } else if (body != null) body = replace(body, login, password);
      builder.method(
        template.method(),
        body == null
          ? HttpRequest.BodyPublishers.noBody()
          : HttpRequest.BodyPublishers.ofString(body)
      );
      var future = http.sendAsync(builder.build(), info ->
        new BoundedBody(1048576)
      );
      HttpResponse<byte[]> response;
      try {
        while (true) {
          checkpoint.run();
          if (
            System.currentTimeMillis() >= deadline
          ) throw new IllegalArgumentException("Account 认证超时");
          try {
            response = future.get(100, TimeUnit.MILLISECONDS);
            break;
          } catch (TimeoutException ignored) {}
        }
      } finally {
        if (!future.isDone()) future.cancel(true);
      }
      if (
        response.statusCode() < 200 || response.statusCode() >= 300
      ) throw new IllegalArgumentException(
        "Account 认证失败：HTTP " + response.statusCode()
      );
      Object json = Json.M.readValue(response.body(), Object.class);
      Map<String, String> headers = new LinkedHashMap<>();
      List<String> sensitive = new ArrayList<>();
      sensitive.add(password);
      for (var mode : Json.obj(c.get("header_mode")).entrySet()) {
        String rule = mode.getValue().toString();
        int start = rule.indexOf('$');
        Object token;
        try {
          token = JsonPath.read(json, rule.substring(start));
        } catch (Exception e) {
          throw new IllegalArgumentException("Account Token JSONPath 提取失败");
        }
        if (
          token == null ||
          token instanceof Map ||
          token instanceof Collection ||
          token.toString().isBlank()
        ) throw new IllegalArgumentException(
          "Account Token 提取结果为空或非标量"
        );
        String raw = token.toString(),
          value = rule.substring(0, start) + raw;
        AuthCurl.validateHeader(mode.getKey(), value);
        headers.put(mode.getKey(), value);
        sensitive.add(raw);
        sensitive.add(value);
      }
      return new Authentication(headers, sensitive, null);
    } catch (Engine.Halt halted) {
      throw halted;
    } catch (IllegalArgumentException e) {
      if (
        e.getMessage() != null && e.getMessage().startsWith("Account ")
      ) throw e;
      throw new IllegalArgumentException("Account 认证模板或 Header 配置无效");
    } catch (Exception e) {
      throw new IllegalArgumentException(
        "Account 认证请求异常、超时或响应格式无效"
      );
    }
  }

  private String replace(String text, String account, String password) {
    var matcher = java.util.regex.Pattern.compile(
      "\\$\\{(account|password)}"
    ).matcher(text);
    StringBuffer out = new StringBuffer();
    while (matcher.find())
      matcher.appendReplacement(
        out,
        java.util.regex.Matcher.quoteReplacement(
          matcher.group(1).equals("account") ? account : password
        )
      );
    matcher.appendTail(out);
    return out.toString();
  }

  private Object resolveJson(Object value, String account, String password) {
    if (value instanceof String s) return replace(s, account, password);
    if (value instanceof List<?> l) return l
      .stream()
      .map(x -> resolveJson(x, account, password))
      .toList();
    if (value instanceof Map<?, ?> m) {
      Map<String, Object> out = new LinkedHashMap<>();
      m.forEach((k, v) ->
        out.put(k.toString(), resolveJson(v, account, password))
      );
      return out;
    }
    return value;
  }

  private String hash(String value) {
    try {
      return HexFormat.of().formatHex(
        MessageDigest.getInstance("SHA-256").digest(
          value.getBytes(StandardCharsets.UTF_8)
        )
      );
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }
}
