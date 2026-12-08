package com.apiflow;

import com.networknt.schema.*;

public final class SchemaCheck {

  public static boolean matches(Object value, Object schema) {
    rejectRemote(schema);
    return JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012)
      .getSchema(Json.M.valueToTree(schema))
      .validate(Json.M.valueToTree(value))
      .isEmpty();
  }

  private static void rejectRemote(Object node) {
    if (node instanceof java.util.Map<?, ?> m) {
      for (var e : m.entrySet()) {
        if (
          (e.getKey().equals("$ref") || e.getKey().equals("$dynamicRef")) &&
          !e.getValue().toString().startsWith("#")
        ) throw new IllegalArgumentException("Schema 仅允许本地引用");
        if (
          e.getKey().equals("$schema") &&
          !java.util.Set.of(
            "https://json-schema.org/draft/2020-12/schema",
            "http://json-schema.org/draft-07/schema#"
          ).contains(e.getValue().toString())
        ) throw new IllegalArgumentException("不支持的 Schema 方言");
        if (e.getKey().equals("$id")) throw new IllegalArgumentException(
          "Schema 不允许外部标识"
        );
        rejectRemote(e.getValue());
      }
    } else if (node instanceof java.util.List<?> l) l.forEach(
      SchemaCheck::rejectRemote
    );
  }
}
