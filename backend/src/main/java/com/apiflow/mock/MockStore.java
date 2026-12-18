package com.apiflow.mock;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MockStore {

  final JdbcTemplate db;

  public MockStore(JdbcTemplate db) {
    this.db = db;
  }

  public JdbcTemplate jdbc() {
    return db;
  }

  long insert(String sql, Object... args) {
    var keys = new GeneratedKeyHolder();
    db.update(c -> {
      var p = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
      for (int i = 0; i < args.length; i++) p.setObject(i + 1, args[i]);
      return p;
    }, keys);
    return keys.getKey().longValue();
  }

  Map<String, Object> one(String table, long id) {
    if (
      !Set.of("mock_endpoint", "mock_rule", "mock_request_log").contains(table)
    ) throw new IllegalArgumentException();
    var rows = db.queryForList("SELECT * FROM " + table + " WHERE id=?", id);
    if (rows.isEmpty()) throw new NoSuchElementException("记录不存在");
    return rows.getFirst();
  }

  Map<String, Object> clean(Map<String, Object> row) {
    Map<String, Object> out = new LinkedHashMap<>();
    row.forEach((k, v) -> {
      StringBuilder name = new StringBuilder();
      boolean upper = false;
      for (char c : k.toCharArray()) {
        if (c == '_') {
          upper = true;
          continue;
        }
        name.append(upper ? Character.toUpperCase(c) : c);
        upper = false;
      }
      out.put(
        name.toString(),
        k.equals("document")
          ? Json.map(Json.str(v))
          : v instanceof Timestamp t
            ? t.toInstant().toString()
            : v
      );
    });
    return out;
  }

  List<Map<String, Object>> list(String sql, Object... args) {
    return db.queryForList(sql, args).stream().map(this::clean).toList();
  }

  static String name(Object value) {
    String n = Json.str(value).trim();
    if (n.isEmpty() || n.length() > 120) throw new IllegalArgumentException(
      "名称需为 1–120 字符"
    );
    return n;
  }

  static long version(Map<String, Object> b) {
    Object v = b.get("version");
    if (v == null) throw new IllegalArgumentException(
      "缺少 version，请刷新后重试"
    );
    return Long.parseLong(v.toString());
  }

  void changed(int n) {
    if (
      n == 0
    ) throw new org.springframework.dao.OptimisticLockingFailureException(
      "记录已更新，请刷新后重试"
    );
  }

  static String hash(String s) {
    try {
      return HexFormat.of().formatHex(
        MessageDigest.getInstance("SHA-256").digest(
          s.getBytes(StandardCharsets.UTF_8)
        )
      );
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  @Transactional
  public Map<String, Object> endpoint(Long id, Map<String, Object> b) {
    String method = Json.str(b.get("method"));
    if (
      !Set.of(
        "GET",
        "POST",
        "PUT",
        "PATCH",
        "DELETE",
        "HEAD",
        "OPTIONS"
      ).contains(method)
    ) throw new IllegalArgumentException("HTTP 方法无效");
    String path = Matcher.path(Json.str(b.get("path")));
    String shape = path.replaceAll("\\{[A-Za-z_][A-Za-z0-9_]*}", "{}");
    shape = hash(shape);
    if (id == null) id = insert(
      "INSERT INTO mock_endpoint(name,method,path,path_shape,enabled) VALUES(?,?,?,?,?)",
      name(b.get("name")),
      method,
      path,
      shape,
      Json.bool(b.get("enabled"))
    );
    else {
      changed(
        db.update(
          "UPDATE mock_endpoint SET name=?,method=?,path=?,path_shape=?,enabled=?,version=version+1 WHERE id=? AND version=?",
          name(b.get("name")),
          method,
          path,
          shape,
          Json.bool(b.get("enabled")),
          id,
          version(b)
        )
      );
    }
    return clean(one("mock_endpoint", id));
  }

  @Transactional
  public Map<String, Object> rule(
    Long id,
    long endpoint,
    Map<String, Object> b
  ) {
    db.queryForObject(
      "SELECT id FROM mock_endpoint WHERE id=? FOR UPDATE",
      Long.class,
      endpoint
    );
    Map<String, Object> doc = Json.obj(b.get("document"));
    Matcher.validate(doc);
    int priority = Json.num(b.get("priority"), 100);
    if (priority < 0 || priority > 100000) throw new IllegalArgumentException(
      "优先级需为 0–100000"
    );
    boolean fallback = Json.bool(b.get("isDefault"));
    if (
      fallback && !Json.arr(doc.getOrDefault("conditions", List.of())).isEmpty()
    ) throw new IllegalArgumentException("默认规则不能包含匹配条件");
    if (
      fallback &&
      db.queryForObject(
        "SELECT COUNT(*) FROM mock_rule WHERE endpoint_id=? AND is_default=true AND id<>?",
        Long.class,
        endpoint,
        id == null ? -1 : id
      ) > 0
    ) throw new IllegalArgumentException("每个接口仅允许一条默认规则");
    if (id == null) id = insert(
      "INSERT INTO mock_rule(endpoint_id,name,priority,enabled,is_default,document) VALUES(?,?,?,?,?,?)",
      endpoint,
      name(b.get("name")),
      priority,
      Json.bool(b.get("enabled")),
      fallback,
      Json.write(doc)
    );
    else {
      if (
        ((Number) one("mock_rule", id).get("endpoint_id")).longValue() !=
        endpoint
      ) throw new IllegalArgumentException("规则不属于该接口");
      changed(
        db.update(
          "UPDATE mock_rule SET name=?,priority=?,enabled=?,is_default=?,document=?,version=version+1 WHERE id=? AND version=?",
          name(b.get("name")),
          priority,
          Json.bool(b.get("enabled")),
          fallback,
          Json.write(doc),
          id,
          version(b)
        )
      );
    }
    return clean(one("mock_rule", id));
  }

  @Transactional
  public void delete(String table, long id) {
    if (
      !Set.of("mock_endpoint", "mock_rule").contains(table)
    ) throw new IllegalArgumentException();
    one(table, id);
    db.update("DELETE FROM " + table + " WHERE id=?", id);
  }

  @Transactional
  public Map<String, Object> copyEndpoint(long id) {
    var old = clean(one("mock_endpoint", id));
    old.put(
      "name",
      Json.str(old.get("name")).substring(
        0,
        Math.min(117, Json.str(old.get("name")).length())
      ) + " 副本"
    );
    old.put("enabled", false);
    old.put(
      "path",
      old.get("path") + "/copy-" + UUID.randomUUID().toString().substring(0, 6)
    );
    var e = endpoint(null, old);
    for (var r : list(
      "SELECT * FROM mock_rule WHERE endpoint_id=? ORDER BY priority,id",
      id
    ))
      rule(null, ((Number) e.get("id")).longValue(), r);
    return e;
  }
}
