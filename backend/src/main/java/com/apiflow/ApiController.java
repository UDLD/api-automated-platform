package com.apiflow;

import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class ApiController {

  private final ProjectService projects;
  private final Catalog catalog;
  private final RunService service;
  private final Access access;
  private final ReportStore reports;

  public ApiController(
    Catalog c,
    RunService s,
    Access a,
    ReportStore rs,
    ProjectService ps
  ) {
    projects = ps;
    catalog = c;
    service = s;
    access = a;
    reports = rs;
  }

  @GetMapping("/csrf")
  public Map<String, String> csrf(CsrfToken token) {
    return Map.of(
      "token",
      token.getToken(),
      "headerName",
      token.getHeaderName()
    );
  }

  @GetMapping("/environment-options")
  public Object environmentOptions() {
    return Arrays.stream(EnvironmentCode.values())
      .map(code -> Map.of("value", code.name(), "label", code.label()))
      .toList();
  }

  @GetMapping("/me")
  public Object me(java.security.Principal p) {
    GlobalRole role = access.role();
    return Map.of(
      "username",
      p.getName(),
      "role",
      role.name(),
      "permissions",
      Map.of(
        "read",
        true,
        "edit",
        role.edits(),
        "manageProjects",
        role.managesProjects(),
        "manageMembers",
        role == GlobalRole.ADMIN
      )
    );
  }

  @GetMapping("/projects")
  public Object projects(@RequestParam(defaultValue = "") String search) {
    return catalog
      .list(null, "PROJECT")
      .stream()
      .filter(p -> access.canRead(Long.valueOf(p.get("id").toString())))
      .filter(p ->
        Json.str(p.get("name"))
          .toLowerCase(java.util.Locale.ROOT)
          .contains(search.toLowerCase(java.util.Locale.ROOT))
      )
      .toList();
  }

  @PostMapping("/projects")
  public Object project(@RequestBody Map<String, Object> b) {
    return catalog.save(null, "PROJECT", null, b);
  }

  @PatchMapping("/projects/{id}")
  public Object updateProject(
    @PathVariable Long id,
    @RequestBody Map<String, Object> body
  ) {
    access.check(id, true, true);
    return catalog.save(null, "PROJECT", id, body);
  }

  @GetMapping("/projects/{id}")
  public Object project(@PathVariable Long id) {
    Definition d = catalog.get(id);
    if (!d.kind.equals("PROJECT")) throw new NoSuchElementException(
      "项目不存在"
    );
    return catalog.view(d);
  }

  @DeleteMapping("/projects/{id}")
  public Object deleteProject(@PathVariable Long id) {
    projects.delete(id);
    return Map.of("ok", true);
  }

  private Set<Long> projectSelection(Long legacy, List<String> values) {
    Set<Long> ids = new LinkedHashSet<>();
    if (legacy != null) ids.add(legacy);
    if (values != null) for (String value : values)
      for (String token : value.split(","))
        if (!token.isBlank()) ids.add(Long.valueOf(token.trim()));
    return ids;
  }

  private Object definitions(String kind, Set<Long> selected, String search) {
    return catalog
      .listAcrossProjects(kind, selected)
      .stream()
      .filter(d -> access.canRead(Long.valueOf(d.get("projectId").toString())))
      .filter(d ->
        Json.str(d.get("name"))
          .toLowerCase(Locale.ROOT)
          .contains(search.toLowerCase(Locale.ROOT))
      )
      .toList();
  }

  @DeleteMapping("/projects/{project}/scenarios/{id}")
  public Object deleteScenario(
    @PathVariable Long project,
    @PathVariable Long id
  ) {
    projects.deleteScenario(project, id);
    return Map.of("ok", true);
  }

  @DeleteMapping("/projects/{project}/apis/{id}")
  public Object deleteApi(@PathVariable Long project, @PathVariable Long id) {
    projects.deleteApi(project, id);
    return Map.of("ok", true);
  }

  @GetMapping("/apis")
  public Object apis(
    @RequestParam(required = false) Long projectId,
    @RequestParam(required = false) List<String> projectIds,
    @RequestParam(defaultValue = "") String search
  ) {
    return definitions("API", projectSelection(projectId, projectIds), search);
  }

  @GetMapping("/scenarios/{id}")
  public Object scenario(@PathVariable Long id) {
    access.requireRead();
    Definition scene = catalog.get(id);
    if (!scene.kind.equals("SCENARIO")) throw new IllegalArgumentException(
      "请选择场景用例"
    );
    return catalog.view(scene);
  }

  @GetMapping("/scenarios")
  public Object scenarios(
    @RequestParam(required = false) List<String> projectIds,
    @RequestParam(defaultValue = "") String search
  ) {
    return definitions("SCENARIO", projectSelection(null, projectIds), search);
  }

  @GetMapping("/simple-cases/{id}")
  public Object simpleCase(@PathVariable Long id) {
    Definition definition = catalog.get(id);
    if (
      !definition.kind.equals("SIMPLE_CASE")
    ) throw new IllegalArgumentException("请选择接口用例");
    return catalog.view(definition);
  }

  @GetMapping("/simple-cases")
  public Object simpleCases(
    @RequestParam(required = false) List<String> projectIds,
    @RequestParam(defaultValue = "") String search
  ) {
    access.requireRead();
    return catalog.searchSimpleCases(
      projectSelection(null, projectIds),
      search
    );
  }

  @DeleteMapping("/projects/{project}/simple-cases/{id}")
  public Object deleteSimpleCase(
    @PathVariable Long project,
    @PathVariable Long id
  ) {
    projects.deleteSimpleCase(project, id);
    return Map.of("ok", true);
  }

  @PostMapping("/simple-cases/{id}/runs")
  @ResponseStatus(org.springframework.http.HttpStatus.ACCEPTED)
  public Object runSimpleCase(
    @PathVariable Long id,
    @RequestBody Map<String, Object> body
  ) {
    if (
      !catalog.get(id).kind.equals("SIMPLE_CASE")
    ) throw new IllegalArgumentException("请选择接口用例");
    return summary(service.manual(id, body));
  }

  @GetMapping("/inspection-jobs")
  public Object globalJobs() {
    return service
      .jobs()
      .findAll()
      .stream()
      .filter(j -> !j.deleted && access.owns(j.ownerUsername))
      .sorted(Comparator.comparing((InspectionJob j) -> j.id).reversed())
      .toList();
  }

  @PostMapping("/inspection-jobs")
  public Object globalJob(@RequestBody Map<String, Object> body) {
    return service.save(null, null, body);
  }

  private String kind(String type) {
    return switch (type) {
      case "environments" -> "ENVIRONMENT";
      case "apis" -> "API";
      case "scenarios" -> "SCENARIO";
      case "simple-cases" -> "SIMPLE_CASE";
      default -> throw new IllegalArgumentException("未知资源");
    };
  }

  @GetMapping("/projects/{project}/{type}")
  public Object list(@PathVariable Long project, @PathVariable String type) {
    catalog.owned(project, null, "PROJECT");
    return catalog.list(project, kind(type));
  }

  @PostMapping("/projects/{project}/{type}")
  public Object create(
    @PathVariable Long project,
    @PathVariable String type,
    @RequestBody Map<String, Object> b
  ) {
    return catalog.save(project, kind(type), null, b);
  }

  @PutMapping("/projects/{project}/{type}/{id}")
  public Object update(
    @PathVariable Long project,
    @PathVariable String type,
    @PathVariable Long id,
    @RequestBody Map<String, Object> b
  ) {
    return catalog.save(project, kind(type), id, b);
  }

  @GetMapping("/projects/{project}/inspection-jobs")
  public Object jobs(@PathVariable Long project) {
    return globalJobs();
  }

  @PostMapping("/projects/{project}/inspection-jobs")
  public Object createJob(
    @PathVariable Long project,
    @RequestBody Map<String, Object> b
  ) {
    return service.save(project, null, b);
  }

  @PatchMapping("/inspection-jobs/{id}")
  public Object updateJob(
    @PathVariable Long id,
    @RequestBody Map<String, Object> b
  ) {
    InspectionJob j = service.jobs().findById(id).orElseThrow();
    return service.save(null, id, b);
  }

  @DeleteMapping("/inspection-jobs/{id}")
  public Object deleteJob(@PathVariable Long id) {
    service.deleteJob(id);
    return Map.of("ok", true);
  }

  @PostMapping("/runs/{id}/rerun")
  public Object rerun(@PathVariable Long id) {
    return summary(service.rerun(id));
  }

  @PostMapping("/inspection-jobs/{id}/enable")
  public Object enable(@PathVariable Long id) {
    return service.enabled(id, true);
  }

  @PostMapping("/inspection-jobs/{id}/pause")
  public Object pause(@PathVariable Long id) {
    return service.enabled(id, false);
  }

  @PostMapping("/inspection-jobs/{id}/runs")
  @ResponseStatus(org.springframework.http.HttpStatus.ACCEPTED)
  public Object trigger(
    @PathVariable Long id,
    @RequestHeader(value = "Idempotency-Key", required = false) String key
  ) {
    return summary(service.trigger(id, "MANUAL", null, key));
  }

  @PostMapping("/scenarios/{id}/runs")
  @ResponseStatus(org.springframework.http.HttpStatus.ACCEPTED)
  public Object manual(
    @PathVariable Long id,
    @RequestBody Map<String, Object> b
  ) {
    return summary(service.manual(id, b));
  }

  @PostMapping("/schedules/preview")
  public Object preview(@RequestBody Map<String, Object> b) {
    return service.preview(b);
  }

  @GetMapping({ "/runs", "/projects/{project}/runs" })
  public Object runs(
    @PathVariable(required = false) Long project,
    @RequestParam(defaultValue = "0") int page,
    @RequestParam(defaultValue = "20") int pageSize,
    @RequestParam(required = false) Long jobId,
    @RequestParam(required = false) String jobName,
    @RequestParam(required = false) String status,
    @RequestParam(required = false) String triggerType,
    @RequestParam(required = false) String from,
    @RequestParam(required = false) String to
  ) {
    org.springframework.data.jpa.domain.Specification<Run> spec = (
      root,
      q,
      cb
    ) -> {
      java.util.List<jakarta.persistence.criteria.Predicate> ps =
        new java.util.ArrayList<>();

      ps.add(cb.isFalse(root.get("hiddenFromHistory")));
      if (jobId != null) ps.add(cb.equal(root.get("jobId"), jobId));
      if (jobName != null && !jobName.isBlank()) {
        String term = jobName
          .trim()
          .toLowerCase(Locale.ROOT)
          .replace("!", "!!")
          .replace("%", "!%")
          .replace("_", "!_");
        String pattern = "%" + term + "%";
        var matchingJobs = q.subquery(Long.class);
        var job = matchingJobs.from(InspectionJob.class);
        matchingJobs
          .select(job.get("id"))
          .where(cb.like(cb.lower(job.get("name")), pattern, '!'));
        ps.add(
          cb.and(
            cb.isNotNull(root.get("jobId")),
            cb.or(
              root.get("jobId").in(matchingJobs),
              cb.like(cb.lower(root.get("name")), pattern, '!')
            )
          )
        );
      }

      if (status != null && !status.isBlank()) ps.add(
        cb.equal(root.get("status"), status)
      );
      if (triggerType != null && !triggerType.isBlank()) ps.add(
        cb.equal(root.get("triggerType"), triggerType)
      );
      if (from != null && !from.isBlank()) ps.add(
        cb.greaterThanOrEqualTo(
          root.get("createdAt"),
          java.time.Instant.parse(from)
        )
      );
      if (to != null && !to.isBlank()) ps.add(
        cb.lessThanOrEqualTo(root.get("createdAt"), java.time.Instant.parse(to))
      );
      return cb.and(ps.toArray(jakarta.persistence.criteria.Predicate[]::new));
    };
    Page<Run> p = service
      .runs()
      .findAll(
        spec,
        PageRequest.of(
          Math.max(0, page),
          Math.min(100, Math.max(1, pageSize)),
          Sort.by(Sort.Direction.DESC, "createdAt", "id")
        )
      );
    return Map.of(
      "items",
      p.getContent().stream().map(this::summary).toList(),
      "total",
      p.getTotalElements(),
      "page",
      p.getNumber(),
      "pageSize",
      p.getSize()
    );
  }

  @PostMapping("/runs/batch-delete")
  public Object deleteRuns(@RequestBody Map<String, List<Long>> body) {
    return Map.of("deletedCount", service.deleteRuns(body.get("ids")));
  }

  @DeleteMapping("/runs/{id}")
  public Object deleteRun(@PathVariable Long id) {
    service.deleteRun(id);
    return Map.of("ok", true);
  }

  @GetMapping("/runs/{id}/flow")
  public Object runFlow(@PathVariable Long id) {
    access.requireRead();
    return RunFlow.view(service.get(id).snapshot);
  }

  @GetMapping("/runs/{id}")
  public Object run(@PathVariable Long id) {
    Run r = service.get(id);
    Map<String, Object> out = summary(r);
    out.put("results", reports.detail(id));
    Map<String, Object> snap = Json.map(r.snapshot);
    out.put("environmentId", snap.get("environmentId"));
    out.put("jobSnapshot", snap.get("job"));
    return out;
  }

  @PostMapping("/runs/{id}/cancel")
  public Object cancel(@PathVariable Long id) {
    service.cancel(id);
    return Map.of("ok", true);
  }

  @GetMapping("/scenario-runs/{id}/steps")
  public Object steps(
    @PathVariable Long id,
    @RequestParam(defaultValue = "0") int page
  ) {
    return reports.stepPage(id, page);
  }

  @GetMapping("/step-runs/{id}/payload")
  public Object payload(@PathVariable Long id) {
    return reports.payload(id);
  }

  private Map<String, Object> summary(Run r) {
    Map<String, Object> o = new LinkedHashMap<>();
    o.put("id", r.id);
    o.put("jobId", r.jobId);
    o.put("name", r.name);
    o.put("status", r.status);
    o.put("environmentCode", r.environmentCode);
    o.put("triggerType", r.triggerType);
    o.put("createdAt", r.createdAt);
    o.put("startedAt", r.startedAt);
    o.put("finishedAt", r.finishedAt);
    o.put("totalCount", r.totalCount);
    o.put("passedCount", r.passedCount);
    o.put("failedCount", r.failedCount);
    o.put("skippedCount", r.skippedCount);
    o.put("errorSummary", r.errorSummary);
    return o;
  }
}
