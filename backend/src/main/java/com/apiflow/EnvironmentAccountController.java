package com.apiflow;

import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(
  "/api/v1/projects/{project}/environments/{environment}/accounts"
)
public class EnvironmentAccountController {

  private final AccountAuthentication service;

  public EnvironmentAccountController(AccountAuthentication s) {
    service = s;
  }

  @GetMapping
  public Object list(
    @PathVariable Long project,
    @PathVariable Long environment
  ) {
    service.environment(project, environment);
    return service.list(environment);
  }

  @PostMapping
  public Object create(
    @PathVariable Long project,
    @PathVariable Long environment,
    @RequestBody Map<String, Object> body
  ) {
    service.environment(project, environment);
    return service.save(environment, null, body);
  }

  @PatchMapping("/{id}")
  public Object update(
    @PathVariable Long project,
    @PathVariable Long environment,
    @PathVariable Long id,
    @RequestBody Map<String, Object> body
  ) {
    service.environment(project, environment);
    return service.save(environment, id, body);
  }

  @DeleteMapping("/{id}")
  public Object delete(
    @PathVariable Long project,
    @PathVariable Long environment,
    @PathVariable Long id
  ) {
    service.environment(project, environment);
    service.delete(environment, id);
    return Map.of("ok", true);
  }

  @PostMapping("/{id}/test")
  public Object test(
    @PathVariable Long project,
    @PathVariable Long environment,
    @PathVariable Long id
  ) {
    service.environment(project, environment);
    return service.test(environment, id);
  }

  @PostMapping("/{id}/refresh")
  public Object refresh(
    @PathVariable Long project,
    @PathVariable Long environment,
    @PathVariable Long id
  ) {
    service.environment(project, environment);
    return service.refresh(environment, id);
  }

  @PostMapping("/parse-curl")
  public Object parse(
    @PathVariable Long project,
    @PathVariable Long environment,
    @RequestBody Map<String, Object> body
  ) {
    service.environment(project, environment);
    var r = AuthCurl.parse(Json.str(body.get("curl")));
    return Map.of(
      "ok",
      true,
      "method",
      r.method(),
      "headerNames",
      r.headers().keySet(),
      "hasBody",
      r.body() != null
    );
  }
}
