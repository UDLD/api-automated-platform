package com.apiflow;

import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProjectService {

  private final Definitions definitions;
  private final Jobs jobs;
  private final Runs runs;
  private final Catalog catalog;
  private final Access access;

  public ProjectService(Definitions d, Jobs j, Runs r, Catalog c, Access a) {
    definitions = d;
    jobs = j;
    runs = r;
    catalog = c;
    access = a;
  }

  @Transactional
  public void delete(Long id) {
    access.check(id, true, true);
    Definition project = catalog.get(id);
    if (!project.kind.equals("PROJECT")) throw new IllegalArgumentException(
      "项目不存在"
    );
    boolean running = runs
      .findAll((root, q, cb) -> root.get("status").in("QUEUED", "RUNNING"))
      .stream()
      .anyMatch(
        r ->
          id.equals(r.projectId) ||
          Json.arr(Json.map(r.snapshot).get("referencedProjects"))
            .stream()
            .anyMatch(v -> id.toString().equals(v.toString()))
      );
    if (running) throw new IllegalArgumentException(
      "项目仍有执行中的任务，请先停止运行"
    );
    Set<Long> apiIds = new HashSet<>(),
      envIds = new HashSet<>();
    definitions
      .findByProjectIdAndKindOrderByIdDesc(id, "API")
      .forEach(d -> apiIds.add(d.id));
    definitions
      .findByProjectIdAndKindOrderByIdDesc(id, "ENVIRONMENT")
      .forEach(d -> envIds.add(d.id));
    for (String kind : List.of("SCENARIO", "SIMPLE_CASE"))
      for (Definition scene : definitions.findByKindOrderByIdDesc(kind)) {
        if (scene.deleted || id.equals(scene.projectId)) continue;
        Catalog.visitHttp(Json.map(scene.document), step -> {
          if (
            apiIds.contains(asLong(step.get("apiId"))) ||
            envIds.contains(asLong(step.get("environmentId")))
          ) throw new IllegalArgumentException(
            "项目被其他项目的场景引用，请先移除引用"
          );
        });
      }
    Set<Long> sceneIds = new HashSet<>();
    for (String kind : List.of("SCENARIO", "SIMPLE_CASE"))
      definitions
        .findByProjectIdAndKindOrderByIdDesc(id, kind)
        .forEach(d -> sceneIds.add(d.id));
    for (InspectionJob j : jobs.findAll())
      if (
        !j.deleted &&
        Json.list(j.scenarioIds)
          .stream()
          .anyMatch(v -> sceneIds.contains(Long.valueOf(v.toString())))
      ) throw new IllegalArgumentException(
        "项目场景仍被巡检 Job 引用，请先调整 Job 用例"
      );
    for (Definition d : definitions.findAll())
      if (id.equals(d.projectId)) d.deleted = true;
    project.deleted = true;
  }

  @Transactional
  public void deleteScenario(Long projectId, Long id) {
    access.requireEdit();
    deleteCase(projectId, id, "SCENARIO");
  }

  @Transactional
  public void deleteSimpleCase(Long projectId, Long id) {
    access.requireEdit();
    deleteCase(projectId, id, "SIMPLE_CASE");
  }

  private void deleteCase(Long projectId, Long id, String kind) {
    Definition scene = catalog.owned(id, projectId, kind);
    for (InspectionJob job : jobs.findAll()) {
      if (
        !job.deleted &&
        Json.list(job.scenarioIds)
          .stream()
          .anyMatch(value -> id.toString().equals(value.toString()))
      ) {
        throw new IllegalArgumentException(
          "用例被巡检 Job“" +
            job.name +
            "”引用，请先从 Job 中移除该用例或删除 Job"
        );
      }
    }
    boolean running = runs
      .findAll((root, query, cb) -> root.get("status").in("QUEUED", "RUNNING"))
      .stream()
      .anyMatch(run ->
        Json.arr(Json.map(run.snapshot).get("scenarios"))
          .stream()
          .anyMatch(value ->
            id.toString().equals(Json.str(Json.obj(value).get("id")))
          )
      );
    if (running) throw new IllegalArgumentException(
      "用例仍有排队或执行中的任务，请先停止并等待运行结束"
    );
    scene.deleted = true;
    scene.updatedBy = access.username();
    scene.updatedAt = java.time.Instant.now().truncatedTo(
      java.time.temporal.ChronoUnit.MICROS
    );
  }

  @Transactional
  public void deleteApi(Long projectId, Long id) {
    access.requireEdit();
    Definition api = catalog.owned(id, projectId, "API");
    for (Definition scene : definitions.findAll()) {
      if (!Catalog.isCaseKind(scene.kind)) continue;
      if (scene.deleted) continue;
      Catalog.visitHttp(Json.map(scene.document), step -> {
        if (id.toString().equals(Json.str(step.get("apiId")))) {
          throw new IllegalArgumentException(
            "接口被用例“" + scene.name + "”引用，请先移除该引用或删除用例"
          );
        }
      });
    }
    boolean running = runs
      .findAll((root, query, cb) -> root.get("status").in("QUEUED", "RUNNING"))
      .stream()
      .anyMatch(run ->
        Json.obj(Json.map(run.snapshot).get("apis")).containsKey(id.toString())
      );
    if (running) throw new IllegalArgumentException(
      "接口仍被排队或执行中的任务使用，请先停止并等待运行结束"
    );
    api.deleted = true;
    api.updatedBy = access.username();
    api.updatedAt = java.time.Instant.now().truncatedTo(
      java.time.temporal.ChronoUnit.MICROS
    );
  }

  private Long asLong(Object value) {
    return value == null ? null : Long.valueOf(value.toString());
  }
}
