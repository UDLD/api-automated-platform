package com.apiflow;

import java.util.*;

final class TestEnvironments {

  static Long configure(
    Catalog catalog,
    Long project,
    String code,
    String base,
    Map<String, Object> variables
  ) {
    Definition env = catalog.environmentForCode(project, code);
    catalog.save(
      project,
      "ENVIRONMENT",
      env.id,
      Map.of(
        "name",
        env.name,
        "version",
        env.version,
        "document",
        Map.of("services", Map.of("default", base), "variables", variables)
      )
    );
    return env.id;
  }
}
