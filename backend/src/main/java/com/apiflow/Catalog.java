package com.apiflow;

import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Catalog {

  private final Definitions definitions;
  private final Secrets secrets;
  private final Access access;
  private final AccountAuthentication authentication;

  public Catalog(
    Definitions d,
    Secrets s,
    Access a,
    AccountAuthentication authentication
  ) {
    this.authentication = authentication;
    definitions = d;
    secrets = s;
    access = a;
  }

  public static boolean isCaseKind(String kind) {
    return Set.of("SCENARIO", "SIMPLE_CASE").contains(kind);
  }

  static void validateSingleCase(Map<String, Object> doc) {
    List<Object> steps = Json.arr(doc.get("steps"));
    if (steps.size() != 1) throw new IllegalArgumentException(
      "接口用例必须且只能包含一个 HTTP 请求"
    );
    Map<String, Object> step = Json.obj(steps.getFirst());
    if (
      !"HTTP".equals(step.get("type")) ||
      Boolean.FALSE.equals(step.get("enabled"))
    ) throw new IllegalArgumentException("接口用例必须为启用的 HTTP 请求");
    for (String field : List.of("then", "else", "children"))
      if (step.containsKey(field)) throw new IllegalArgumentException(
        "接口用例不支持嵌套步骤"
      );
    if (
      doc.containsKey("finally") &&
      (!(doc.get("finally") instanceof List<?>) ||
        !Json.arr(doc.get("finally")).isEmpty())
    ) throw new IllegalArgumentException("接口用例不支持清理步骤");
    if (
      step.containsKey("onFailure") && !"STOP".equals(step.get("onFailure"))
    ) throw new IllegalArgumentException("接口用例请求失败后停止");
  }

  public Definition get(Long id) {
    return definitions
      .findById(id)
      .filter(d -> !d.deleted)
      .orElseThrow(() -> new NoSuchElementException("资源不存在"));
  }

  public Definition owned(Long id, Long project, String kind) {
    Definition d = get(id);
    if (
      !Objects.equals(d.projectId, project) || !d.kind.equals(kind)
    ) throw new IllegalArgumentException("资源类型或项目不匹配");
    return d;
  }

  public List<Map<String, Object>> list(Long project, String kind) {
    return (
      kind.equals("PROJECT")
        ? definitions.findByKindOrderByIdDesc(kind)
        : definitions.findByProjectIdAndKindOrderByIdDesc(project, kind)
    )
      .stream()
      .filter(d -> !d.deleted)
      .sorted((a, b) ->
        kind.equals("ENVIRONMENT")
          ? Integer.compare(
              EnvironmentCode.parse(a.environmentCode).ordinal(),
              EnvironmentCode.parse(b.environmentCode).ordinal()
            )
          : 0
      )
      .map(this::view)
      .toList();
  }

  public List<Map<String, Object>> listAcrossProjects(
    String kind,
    Set<Long> selected
  ) {
    return definitions
      .findByKindOrderByIdDesc(kind)
      .stream()
      .filter(
        d ->
          !d.deleted && (selected.isEmpty() || selected.contains(d.projectId))
      )
      .filter(d ->
        definitions
          .findById(d.projectId)
          .filter(project -> !project.deleted)
          .isPresent()
      )
      .map(this::view)
      .toList();
  }

  public List<Map<String, Object>> searchSimpleCases(
    Set<Long> projects,
    String query
  ) {
    String search = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
    Map<String, Map<String, Object>> apis = new HashMap<>();
    for (Map<String, Object> api : listAllApis(null))
      apis.put(api.get("id").toString(), api);
    return listAcrossProjects("SIMPLE_CASE", projects)
      .stream()
      .filter(testCase -> {
        if (
          search.isEmpty() ||
          Json.str(testCase.get("name"))
            .toLowerCase(Locale.ROOT)
            .contains(search)
        ) return true;
        List<Object> steps = Json.arr(
          Json.obj(testCase.get("document")).get("steps")
        );
        if (steps.isEmpty()) return false;
        Map<String, Object> api = apis.get(
          Json.str(Json.obj(steps.getFirst()).get("apiId"))
        );
        return (
          api != null &&
          (Json.str(api.get("name"))
            .toLowerCase(Locale.ROOT)
            .contains(search) ||
            Json.str(Json.obj(api.get("document")).get("path"))
              .toLowerCase(Locale.ROOT)
              .contains(search))
        );
      })
      .toList();
  }

  public List<Map<String, Object>> listAllApis(Long project) {
    return (
      project == null
        ? definitions.findByKindOrderByIdDesc("API")
        : definitions.findByProjectIdAndKindOrderByIdDesc(project, "API")
    )
      .stream()
      .filter(d -> !d.deleted)
      .filter(d ->
        definitions
          .findById(d.projectId)
          .filter(p -> !p.deleted)
          .isPresent()
      )
      .map(this::view)
      .toList();
  }

  public Map<String, Object> view(Definition d) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("id", d.id);
    out.put("projectId", d.projectId);
    out.put("name", d.name);
    out.put("kind", d.kind);
    out.put("createdBy", d.createdBy);
    out.put("createdAt", d.createdAt == null ? null : d.createdAt.toString());
    out.put("updatedBy", d.updatedBy);
    out.put("updatedAt", d.updatedAt == null ? null : d.updatedAt.toString());
    out.put(
      Set.of("API", "SCENARIO", "SIMPLE_CASE").contains(d.kind)
        ? "revision"
        : "version",
      d.version
    );
    Map<String, Object> doc = Json.map(d.document);
    if (d.kind.equals("ENVIRONMENT")) {
      out.put("code", d.environmentCode);
      Map<String, Object> safe = new LinkedHashMap<>();
      Json.obj(doc.get("secrets")).forEach((k, v) -> safe.put(k, "******"));
      doc.put("secrets", safe);
    }
    out.put("document", doc);
    return out;
  }

  @Transactional
  public Map<String, Object> save(
    Long project,
    String kind,
    Long id,
    Map<String, Object> input
  ) {
    if (
      !Set.of(
        "PROJECT",
        "ENVIRONMENT",
        "API",
        "SCENARIO",
        "SIMPLE_CASE"
      ).contains(kind)
    ) throw new IllegalArgumentException("不支持的资源类型");
    if (!kind.equals("PROJECT")) {
      Definition p = get(project);
      if (!p.kind.equals("PROJECT")) throw new IllegalArgumentException(
        "项目不存在"
      );
    }
    if (
      kind.equals("ENVIRONMENT") && id == null
    ) throw new IllegalArgumentException("项目环境固定为四套，请编辑已有环境");
    Definition d = id == null ? new Definition() : get(id);
    if (
      id != null &&
      (!d.kind.equals(kind) || !Objects.equals(d.projectId, project))
    ) throw new IllegalArgumentException("资源不匹配");
    if (
      id != null &&
      !Objects.equals(
        d.version,
        Long.valueOf(
          Json.str(input.getOrDefault("revision", input.get("version")))
        )
      )
    ) throw new org.springframework.dao.OptimisticLockingFailureException(
      "配置已更新，请刷新"
    );
    Long targetProject = project;
    if (
      kind.equals("SCENARIO") && id != null && input.containsKey("projectId")
    ) {
      access.requireEdit();
      targetProject = Long.valueOf(Json.str(input.get("projectId")));
      Definition target = get(targetProject);
      if (!target.kind.equals("PROJECT")) throw new IllegalArgumentException(
        "目标项目不存在"
      );
    }
    String name = Json.str(input.get("name")).trim();
    if (
      name.isBlank() || name.length() > 120
    ) throw new IllegalArgumentException("名称长度需为 1~120");
    Map<String, Object> doc = Json.map(
      Json.write(Json.obj(input.get("document")))
    );
    if (kind.equals("ENVIRONMENT")) {
      for (String field : List.of("services", "variables", "secrets"))
        if (
          doc.containsKey(field) && !(doc.get(field) instanceof Map)
        ) throw new IllegalArgumentException(field + " 必须为 JSON 对象");
      EnvironmentCode code = EnvironmentCode.parse(d.environmentCode);
      if (!name.equals(code.label())) throw new IllegalArgumentException(
        "固定环境不可重命名"
      );
      if (
        doc.containsKey("code") && !code.name().equals(doc.get("code"))
      ) throw new IllegalArgumentException("固定环境编码不可修改");
      doc.put("code", code.name());

      Map<String, Object> old =
        id == null ? Map.of() : Json.obj(Json.map(d.document).get("secrets"));
      Map<String, Object> encrypted = new LinkedHashMap<>();
      Json.obj(doc.get("secrets")).forEach((k, v) -> {
        if ("******".equals(v) && old.containsKey(k)) encrypted.put(
          k,
          old.get(k)
        );
        else encrypted.put(k, secrets.encrypt(Json.str(v)));
      });
      doc.put("secrets", encrypted);
      for (var address : Json.obj(doc.get("services")).values()) {
        try {
          java.net.URI uri = java.net.URI.create(Json.str(address));
          if (
            !Set.of("http", "https").contains(uri.getScheme()) ||
            uri.getHost() == null ||
            uri.getUserInfo() != null
          ) throw new IllegalArgumentException();
        } catch (Exception e) {
          throw new IllegalArgumentException(
            "服务地址必须为有效的 HTTP(S) URL"
          );
        }
      }
    }
    if (kind.equals("API")) {
      if (
        !Set.of(
          "GET",
          "POST",
          "PUT",
          "PATCH",
          "DELETE",
          "HEAD",
          "OPTIONS"
        ).contains(Json.str(doc.get("method")))
      ) throw new IllegalArgumentException("无效 HTTP 方法");
      if (
        !Json.str(doc.get("path")).startsWith("/")
      ) throw new IllegalArgumentException("接口路径需以 / 开头");
    }
    if (isCaseKind(kind)) {
      CaseVariables.validate(doc);
      if (kind.equals("SIMPLE_CASE")) {
        access.requireEdit();
        validateSingleCase(doc);
        Map<String, Object> request = Json.obj(
          Json.arr(doc.get("steps")).getFirst()
        );
        Definition api = apiForStep(request);
        targetProject = api.projectId;
        request.put("projectId", api.projectId);
      }
      doc.put(
        "supportedEnvironments",
        EnvironmentCode.supported(
          doc.getOrDefault("supportedEnvironments", List.of("Test"))
        )
      );
      visitHttp(doc, step -> step.remove("environmentId"));

      ScenarioValidator.validate(doc);
      validateReferences(doc, targetProject);
    }
    d.projectId = targetProject;
    d.kind = kind;
    d.name = name;
    d.document = Json.write(doc);
    java.time.Instant changedAt = java.time.Instant.now().truncatedTo(
      java.time.temporal.ChronoUnit.MICROS
    );
    if (id == null) {
      d.createdBy = access.username();
      d.createdAt = changedAt;
    }
    d.updatedBy = access.username();
    d.updatedAt = changedAt;
    definitions.saveAndFlush(d);
    if (kind.equals("PROJECT") && id == null) {
      for (var code : EnvironmentCode.values()) {
        Definition env = new Definition();
        env.kind = "ENVIRONMENT";
        env.projectId = d.id;
        env.name = code.label();
        env.environmentCode = code.name();
        env.document = Json.write(
          Map.of(
            "code",
            code.name(),
            "services",
            Map.of(),
            "variables",
            Map.of(),
            "secrets",
            Map.of()
          )
        );
        env.createdBy = access.username();
        env.createdAt = changedAt;
        env.updatedBy = access.username();
        env.updatedAt = changedAt;
        definitions.save(env);
      }
      definitions.flush();
    }
    return view(d);
  }

  private void validateReferences(Object node, Long project) {
    visitHttp(node, step -> {
      Definition api = apiForStep(step);
      if (
        step.containsKey("projectId") &&
        !api.projectId.equals(Long.valueOf(Json.str(step.get("projectId"))))
      ) throw new IllegalArgumentException("HTTP 步骤的接口与项目不匹配");
      if (
        org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication() !=
        null
      ) access.check(api.projectId, true, false);
    });
  }

  public Definition apiForStep(Map<String, Object> step) {
    if (step.containsKey("apiId")) {
      Definition api = get(Long.valueOf(Json.str(step.get("apiId"))));
      if (!api.kind.equals("API")) throw new IllegalArgumentException(
        "HTTP 步骤需选择接口"
      );
      get(api.projectId);
      return api;
    }
    throw new IllegalArgumentException("HTTP 步骤需选择接口");
  }

  public static void visitHttp(
    Object node,
    java.util.function.Consumer<Map<String, Object>> consumer
  ) {
    if (node instanceof Map<?, ?> m) {
      if ("HTTP".equals(m.get("type"))) consumer.accept(Json.obj(node));
      for (Object v : m.values()) visitHttp(v, consumer);
    } else if (node instanceof List<?> l) l.forEach(v ->
      visitHttp(v, consumer)
    );
  }

  public Map<String, Object> referenceSnapshot(
    List<Map<String, Object>> scenarios,
    String actor,
    String environmentCode
  ) {
    Map<String, Object> apis = new LinkedHashMap<>(),
      environments = new LinkedHashMap<>();
    Set<Long> projects = new LinkedHashSet<>();
    for (var scenario : scenarios) {
      Long project = Long.valueOf(scenario.get("projectId").toString());
      Object doc = scenario.get("document");
      validateReferences(doc, project);
      visitHttp(doc, step -> {
        Definition api = apiForStep(step);
        access.checkExecuteAs(api.projectId, actor);
        projects.add(api.projectId);
        apis.put(api.id.toString(), Json.map(api.document));
        Definition target = environmentForCode(api.projectId, environmentCode);
        String service = Json.str(Json.map(api.document).get("service"));
        if (
          Json.str(
            Json.obj(Json.map(target.document).get("services")).get(service)
          ).isBlank()
        ) throw new IllegalArgumentException(
          "项目 " +
            get(api.projectId).name +
            " 的 " +
            target.name +
            " 未配置服务 " +
            service
        );
        step.put("environmentId", target.id);
        step.put("projectId", api.projectId);
        Map<String, Object> targetSnapshot = Json.obj(
          environments.computeIfAbsent(target.id.toString(), key -> {
            Map<String, Object> env = Json.map(target.document);
            env.put("authenticationAccounts", new LinkedHashMap<>());
            return env;
          })
        );
        String accountName = Json.str(
          step.containsKey("accountName")
            ? step.get("accountName")
            : Json.map(api.document).get("accountName")
        );
        step.put("accountName", accountName);
        if (!accountName.isBlank()) Json.obj(
          targetSnapshot.get("authenticationAccounts")
        ).put(accountName, authentication.snapshot(target.id, accountName));
      });
    }
    return Map.of(
      "apis",
      apis,
      "stepEnvironments",
      environments,
      "referencedProjects",
      projects
    );
  }

  public Definition environmentForCode(Long project, String code) {
    get(project);
    return definitions
      .findByProjectIdAndKindAndEnvironmentCodeAndDeletedFalse(
        project,
        "ENVIRONMENT",
        EnvironmentCode.parse(code).name()
      )
      .orElseThrow(() ->
        new IllegalArgumentException("项目缺少固定环境，请检查配置")
      );
  }

  public void requireSupported(Definition scene, String code) {
    if (
      !EnvironmentCode.supported(
        Json.map(scene.document).getOrDefault(
          "supportedEnvironments",
          List.of("Test")
        )
      ).contains(EnvironmentCode.parse(code).name())
    ) throw new IllegalArgumentException(
      "场景 " + scene.name + " 不支持 " + EnvironmentCode.parse(code).label()
    );
  }

  public Map<String, Object> environmentSnapshot(Long id, Long project) {
    get(project);
    return Json.map(owned(id, project, "ENVIRONMENT").document);
  }

  public Map<String, Object> scenarioSnapshot(Long id, Long project) {
    Definition scene = get(id);
    if (
      !isCaseKind(scene.kind) || !Objects.equals(scene.projectId, project)
    ) throw new IllegalArgumentException("用例类型或项目不匹配");
    if (scene.kind.equals("SIMPLE_CASE")) validateSingleCase(
      Json.map(scene.document)
    );
    ScenarioValidator.validate(Json.map(scene.document));
    return new LinkedHashMap<>(view(scene));
  }

  public Map<String, Object> decryptEnvironment(Map<String, Object> snapshot) {
    Map<String, Object> env = new LinkedHashMap<>(
      Json.obj(snapshot.get("variables"))
    );
    Json.obj(snapshot.get("secrets")).forEach((k, v) ->
      env.put(k, secrets.decrypt(Json.str(v)))
    );
    return env;
  }
}
