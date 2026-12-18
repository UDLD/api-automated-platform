package com.apiflow.mock;

import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/mock")
public class MockAdminController {

  final MockStore store;
  final MockRuntimeController runtime;

  public MockAdminController(MockStore store, MockRuntimeController runtime) {
    this.store = store;
    this.runtime = runtime;
  }

  @GetMapping("/endpoints")
  public Object endpoints(@RequestParam(defaultValue = "") String search) {
    return store
      .list("SELECT * FROM mock_endpoint ORDER BY id DESC")
      .stream()
      .filter(
        e ->
          search.isBlank() ||
          Json.str(e.get("name"))
            .toLowerCase(Locale.ROOT)
            .contains(search.toLowerCase(Locale.ROOT)) ||
          Json.str(e.get("path"))
            .toLowerCase(Locale.ROOT)
            .contains(search.toLowerCase(Locale.ROOT))
      )
      .toList();
  }

  @PostMapping("/endpoints")
  public Object create(@RequestBody Map<String, Object> b) {
    return store.endpoint(null, b);
  }

  @PutMapping("/endpoints/{id}")
  public Object update(
    @PathVariable long id,
    @RequestBody Map<String, Object> b
  ) {
    return store.endpoint(id, b);
  }

  @DeleteMapping("/endpoints/{id}")
  public Object deleteEndpoint(@PathVariable long id) {
    store.delete("mock_endpoint", id);
    return Map.of("ok", true);
  }

  @PostMapping("/endpoints/{id}/copy")
  public Object copy(@PathVariable long id) {
    return store.copyEndpoint(id);
  }

  @GetMapping("/endpoints/{id}/rules")
  public Object rules(@PathVariable long id) {
    store.one("mock_endpoint", id);
    return store.list(
      "SELECT * FROM mock_rule WHERE endpoint_id=? ORDER BY is_default,priority,id",
      id
    );
  }

  @PostMapping("/endpoints/{id}/rules")
  public Object createRule(
    @PathVariable long id,
    @RequestBody Map<String, Object> b
  ) {
    return store.rule(null, id, b);
  }

  @PutMapping("/rules/{id}")
  public Object updateRule(
    @PathVariable long id,
    @RequestBody Map<String, Object> b
  ) {
    return store.rule(
      id,
      ((Number) store.one("mock_rule", id).get("endpoint_id")).longValue(),
      b
    );
  }

  @DeleteMapping("/rules/{id}")
  public Object deleteRule(@PathVariable long id) {
    store.delete("mock_rule", id);
    return Map.of("ok", true);
  }

  @PostMapping("/preview")
  public Object preview(@RequestBody Map<String, Object> b) {
    var match = runtime.match(
      new Matcher.Input(
        Json.str(b.get("method")),
        Matcher.path(Json.str(b.get("path"))),
        Json.obj(b.get("query")),
        Json.obj(b.get("headers")),
        b.get("body")
      )
    );
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("endpoint", match.endpoint());
    result.put("rule", match.rule());
    result.put("diagnostics", match.diagnostics());
    result.put("note", "预览已保存的规则，不等待延迟，也不写入调用日志。");
    return result;
  }

  @PostMapping("/parse-curl")
  public Object parse(@RequestBody Map<String, Object> b) {
    return Curl.parse(Json.str(b.get("curl")));
  }

  @GetMapping("/logs")
  public Object logs(
    @RequestParam(required = false) Long endpointId,
    @RequestParam(required = false) Integer status,
    @RequestParam(defaultValue = "") String traceId,
    @RequestParam(defaultValue = "0") int page
  ) {
    if (page < 0) throw new IllegalArgumentException("页码无效");
    String where = " WHERE 1=1";
    List<Object> args = new ArrayList<>();
    if (endpointId != null) {
      where += " AND endpoint_id=?";
      args.add(endpointId);
    }
    if (status != null) {
      where += " AND status=?";
      args.add(status);
    }
    if (!traceId.isBlank()) {
      where += " AND trace_id=?";
      args.add(traceId);
    }
    long count = store
      .jdbc()
      .queryForObject(
        "SELECT COUNT(*) FROM mock_request_log" + where,
        Long.class,
        args.toArray()
      );
    args.add((long) page * 20);
    return Map.of(
      "items",
      store.list(
        "SELECT * FROM mock_request_log" +
          where +
          " ORDER BY id DESC LIMIT 20 OFFSET ?",
        args.toArray()
      ),
      "total",
      count
    );
  }
}
