package com.apiflow;

import java.util.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/projects/{project}/openapi")
public class ImportController {

  private final Catalog catalog;

  public ImportController(Catalog c) {
    catalog = c;
  }

  @PostMapping
  @Transactional
  public Object importJson(
    @PathVariable Long project,
    @RequestBody Map<String, Object> in
  ) {
    Map<String, Object> spec = Json.obj(in.get("spec"));
    if (
      !Json.str(spec.get("openapi")).startsWith("3.")
    ) throw new IllegalArgumentException("当前支持 OpenAPI 3 JSON 文档");
    String service = Json.str(in.getOrDefault("service", "default"));
    List<Object> out = new ArrayList<>();
    for (var path : Json.obj(spec.get("paths")).entrySet())
      for (var method : Json.obj(path.getValue()).entrySet()) {
        if (
          !Set.of(
            "get",
            "post",
            "put",
            "patch",
            "delete",
            "head",
            "options"
          ).contains(method.getKey())
        ) continue;
        Map<String, Object> operation = Json.obj(method.getValue());
        String name = Json.str(
          operation.getOrDefault(
            "summary",
            method.getKey().toUpperCase() + " " + path.getKey()
          )
        );
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("method", method.getKey().toUpperCase());
        doc.put("path", path.getKey());
        doc.put("service", service);
        Map<String, Object> query = new LinkedHashMap<>();
        Map<String, Object> headers = new LinkedHashMap<>();
        List<Object> parameters = new ArrayList<>(
          Json.arr(Json.obj(path.getValue()).get("parameters"))
        );
        parameters.addAll(Json.arr(operation.get("parameters")));
        for (Object p : parameters) {
          Map<String, Object> param = Json.obj(p);
          Object sample = param.getOrDefault(
            "example",
            Json.obj(param.get("schema")).getOrDefault("default", "")
          );
          if ("query".equals(param.get("in"))) query.put(
            Json.str(param.get("name")),
            sample
          );
          if ("header".equals(param.get("in"))) headers.put(
            Json.str(param.get("name")),
            sample
          );
        }
        doc.put("query", query);
        doc.put("headers", headers);
        Map<String, Object> content = Json.obj(
          Json.obj(operation.get("requestBody")).get("content")
        );
        Map<String, Object> json = Json.obj(content.get("application/json"));
        if (json.containsKey("example")) doc.put("body", json.get("example"));
        out.add(
          catalog.save(
            project,
            "API",
            null,
            Map.of("name", name, "document", doc)
          )
        );
        if (out.size() > 500) throw new IllegalArgumentException(
          "单次最多导入 500 个接口"
        );
      }
    if (out.isEmpty()) throw new IllegalArgumentException("未找到可导入接口");
    return Map.of("items", out, "count", out.size());
  }
}
