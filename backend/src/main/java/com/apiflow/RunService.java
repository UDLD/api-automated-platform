package com.apiflow;

import java.time.*;
import java.util.*;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RunService {

  final Jobs jobs;
  final Runs runs;
  final Catalog catalog;
  final ReportStore reports;
  final ScheduleGaps gaps;
  final Access access;

  public RunService(
    Jobs j,
    Runs r,
    Catalog c,
    ReportStore rs,
    ScheduleGaps g,
    Access a
  ) {
    gaps = g;
    access = a;
    jobs = j;
    runs = r;
    catalog = c;
    reports = rs;
  }

  public Jobs jobs() {
    return jobs;
  }

  public Runs runs() {
    return runs;
  }

  public Instant next(InspectionJob j, Instant after) {
    if ("INTERVAL".equals(j.scheduleType)) return after.plusSeconds(
      j.intervalSeconds
    );
    var next = CronExpression.parse(j.cronExpression).next(
      after.atZone(ZoneId.of(j.zoneId))
    );
    if (next == null) throw new IllegalArgumentException("Cron 无未来触发时间");
    return next.toInstant();
  }

  public List<String> preview(Map<String, Object> in) {
    InspectionJob j = new InspectionJob();
    j.scheduleType = Json.str(in.getOrDefault("scheduleType", "CRON"));
    j.intervalSeconds = Json.num(in.get("intervalSeconds"), 300);
    j.cronExpression = Json.str(in.get("cronExpression"));
    j.zoneId = Json.str(in.getOrDefault("zoneId", "Asia/Shanghai"));
    validateSchedule(j);
    List<String> out = new ArrayList<>();
    Instant t = Instant.now();
    for (int i = 0; i < 5; i++) {
      t = next(j, t);
      out.add(t.toString());
    }
    return out;
  }

  private void validateSchedule(InspectionJob j) {
    ZoneId.of(j.zoneId);
    if ("INTERVAL".equals(j.scheduleType)) {
      if (
        j.intervalSeconds < 10 || j.intervalSeconds > 2592000
      ) throw new IllegalArgumentException("间隔范围为 10 秒至 30 天");
    } else if ("CRON".equals(j.scheduleType)) CronExpression.parse(
      j.cronExpression
    );
    else throw new IllegalArgumentException("无效调度类型");
  }

  @Transactional
  public InspectionJob save(Long project, Long id, Map<String, Object> in) {
    InspectionJob j =
      id == null ? new InspectionJob() : jobs.locked(id).orElseThrow();
    if (
      id != null &&
      !Objects.equals(j.version, Long.valueOf(Json.str(in.get("version"))))
    ) throw new org.springframework.dao.OptimisticLockingFailureException(
      "Job 已更新"
    );
    j.projectId = null;
    j.ownerUsername = access.username();
    j.name = Json.str(in.get("name"));
    if (j.name.isBlank()) throw new IllegalArgumentException(
      "Job 名称不能为空"
    );
    j.environmentCode = EnvironmentCode.parse(in.get("environmentCode")).name();
    j.environmentId = null;
    List<Object> ids = Json.arr(in.get("scenarioIds"));
    if (ids.isEmpty() || ids.size() > 100) throw new IllegalArgumentException(
      "请选择 1~100 个用例"
    );
    Set<Long> distinct = new HashSet<>();
    for (Object v : ids) {
      long sid = Long.parseLong(v.toString());
      if (!distinct.add(sid)) throw new IllegalArgumentException(
        "不能重复选择用例"
      );
      Definition scene = catalog.get(sid);
      if (!Catalog.isCaseKind(scene.kind)) throw new IllegalArgumentException(
        "请选择用例"
      );
      access.checkExecuteAs(scene.projectId, access.username());
      catalog.requireSupported(scene, j.environmentCode);
    }
    j.scenarioIds = Json.write(ids);
    j.scenarioEnvironmentsJson = "{}";
    createGlobal(
      ids,
      j.environmentCode,
      Json.obj(in.get("params")),
      access.username()
    );
    j.scheduleType = Json.str(in.getOrDefault("scheduleType", "INTERVAL"));
    j.intervalSeconds = Json.num(in.get("intervalSeconds"), 300);
    j.cronExpression = Json.str(in.get("cronExpression"));
    j.zoneId = Json.str(in.getOrDefault("zoneId", "Asia/Shanghai"));
    j.timeoutSeconds = Json.num(in.get("timeoutSeconds"), 1800);
    if (
      j.timeoutSeconds < 1 || j.timeoutSeconds > 1800
    ) throw new IllegalArgumentException("Job 超时范围为 1~1800 秒");
    j.paramsJson = Json.write(Json.obj(in.get("params")));
    j.failFast = Boolean.TRUE.equals(in.get("failFast"));
    validateSchedule(j);
    j.enabled = Boolean.TRUE.equals(in.get("enabled"));
    j.nextFireAt = j.enabled ? next(j, Instant.now()) : null;
    if (id == null) {
      j.createdBy = access.username();
      j.createdAt = Instant.now().truncatedTo(
        java.time.temporal.ChronoUnit.MICROS
      );
    }
    j.updatedBy = access.username();
    j.updatedAt = Instant.now().truncatedTo(
      java.time.temporal.ChronoUnit.MICROS
    );
    return jobs.saveAndFlush(j);
  }

  @Transactional
  public InspectionJob enabled(Long id, boolean on) {
    InspectionJob j = jobs.locked(id).orElseThrow();
    if (on) createGlobal(
      Json.list(j.scenarioIds),
      j.environmentCode,
      Json.map(j.paramsJson),
      j.ownerUsername == null ? access.username() : j.ownerUsername
    );
    j.enabled = on;
    j.updatedBy = access.username();
    j.updatedAt = Instant.now().truncatedTo(
      java.time.temporal.ChronoUnit.MICROS
    );
    j.nextFireAt = on ? next(j, Instant.now()) : null;
    return j;
  }

  @Transactional
  public Run trigger(Long jobId, String type, Instant expected, String key) {
    InspectionJob j = jobs.locked(jobId).orElseThrow();
    if (j.deleted) throw new IllegalArgumentException("Job 已删除");
    if (key != null) {
      var existing = runs.findByJobIdAndIdempotencyKey(j.id, key);
      if (existing.isPresent()) return existing.get();
    }
    if (
      expected != null && (!j.enabled || !expected.equals(j.nextFireAt))
    ) return null;
    Instant scheduled = j.nextFireAt;
    if (
      expected != null && scheduled.isBefore(Instant.now().minusSeconds(60))
    ) {
      ScheduleGap gap = new ScheduleGap();
      gap.jobId = j.id;
      gap.missedFrom = scheduled;
      Instant now = Instant.now();
      if ("INTERVAL".equals(j.scheduleType)) {
        long n =
          java.time.Duration.between(scheduled, now).getSeconds() /
            j.intervalSeconds +
          1;
        gap.missedCount = n;
        gap.missedTo = scheduled.plusSeconds((n - 1) * j.intervalSeconds);
        j.nextFireAt = scheduled.plusSeconds(n * j.intervalSeconds);
      } else {
        long n = 0;
        Instant cursor = scheduled,
          last = scheduled;
        while (!cursor.isAfter(now) && n < 100000) {
          last = cursor;
          cursor = next(j, cursor);
          n++;
        }
        gap.missedCount = n;
        gap.missedTo = last;
        j.nextFireAt = cursor.isAfter(now) ? cursor : next(j, now);
      }
      gaps.save(gap);
      return null;
    }

    if (expected != null) j.nextFireAt = next(j, scheduled);
    Run r;
    try {
      r = createGlobal(
        Json.list(j.scenarioIds),
        j.environmentCode,
        Json.map(j.paramsJson),
        expected == null
          ? access.username()
          : j.ownerUsername == null
            ? access.username()
            : j.ownerUsername
      );
    } catch (
      org.springframework.security.access.AccessDeniedException
      | IllegalArgumentException
      | NoSuchElementException denied
    ) {
      if (expected == null) throw denied;
      r = new Run();
      r.ownerUsername = j.ownerUsername;
      r.totalCount = Json.list(j.scenarioIds).size();
      r.failedCount = r.totalCount;
      r.status = "FAILED";
      r.finishedAt = Instant.now();
      r.snapshot = "{}";
      r.errorSummary =
        denied.getMessage() == null
          ? "巡检配置校验失败"
          : denied
              .getMessage()
              .substring(0, Math.min(250, denied.getMessage().length()));
      r.environmentCode = j.environmentCode;
    }
    r.jobId = j.id;
    r.name = j.name;
    r.triggerType = type;
    r.scheduledAt = expected;
    r.idempotencyKey = key;
    r.timeoutSeconds = j.timeoutSeconds;
    Map<String, Object> snapshot = Json.map(r.snapshot);
    snapshot.put(
      "job",
      Map.of(
        "id",
        j.id,
        "name",
        j.name,
        "version",
        j.version,
        "scheduleType",
        j.scheduleType,
        "zoneId",
        j.zoneId
      )
    );
    snapshot.put("failFast", j.failFast);
    r.snapshot = Json.write(snapshot);
    if (j.activeRunId != null && !r.status.equals("FAILED")) {
      r.status = "SKIPPED";
      r.finishedAt = Instant.now();
      r.skippedCount = r.totalCount;
      r.errorSummary = "上一轮仍在执行";
    }
    runs.saveAndFlush(r);
    if (r.status.equals("QUEUED")) j.activeRunId = r.id;
    return r;
  }

  private Run createGlobal(
    List<Object> ids,
    String environmentCode,
    Map<String, Object> params,
    String actor
  ) {
    Run r = new Run();
    r.ownerUsername = actor;
    r.environmentCode = EnvironmentCode.parse(environmentCode).name();
    r.totalCount = ids.size();
    List<Map<String, Object>> scenes = new ArrayList<>();
    Set<Long> projects = new LinkedHashSet<>();
    for (Object value : ids) {
      Long sid = Long.valueOf(value.toString());
      Definition scene = catalog.get(sid);
      if (!Catalog.isCaseKind(scene.kind)) throw new IllegalArgumentException(
        "用例不存在"
      );
      access.checkExecuteAs(scene.projectId, actor);
      projects.add(scene.projectId);
      catalog.requireSupported(scene, environmentCode);
      Long envId = catalog
        .environmentForCode(scene.projectId, environmentCode)
        .id;
      Map<String, Object> copy = catalog.scenarioSnapshot(sid, scene.projectId);
      copy.put(
        "executionEnvironment",
        catalog.environmentSnapshot(envId, scene.projectId)
      );
      copy.put("executionEnvironmentId", envId);
      copy.put(
        "projectVariables",
        Json.obj(
          Json.map(catalog.get(scene.projectId).document).get("variables")
        )
      );
      scenes.add(copy);
    }
    Map<String, Object> snap = new LinkedHashMap<>(
      catalog.referenceSnapshot(scenes, actor, environmentCode)
    );
    for (Object p : (Collection<?>) snap.get("referencedProjects"))
      projects.add(Long.valueOf(p.toString()));
    snap.put("referencedProjects", projects);
    snap.put("scenarios", scenes);
    snap.put("params", params);
    snap.put("environmentCode", environmentCode);
    if (!scenes.isEmpty()) {
      snap.put("environment", scenes.getFirst().get("executionEnvironment"));
      snap.put(
        "environmentId",
        scenes.getFirst().get("executionEnvironmentId")
      );
      snap.put("project", scenes.getFirst().get("projectVariables"));
    }
    r.snapshot = Json.write(snap);
    return r;
  }

  @Transactional
  public Run manual(Long scenario, Map<String, Object> in) {
    Definition d = catalog.get(scenario);
    if (!Catalog.isCaseKind(d.kind)) throw new IllegalArgumentException(
      "请选择用例"
    );
    Run r = createGlobal(
      List.of(scenario),
      EnvironmentCode.parse(in.get("environmentCode")).name(),
      Json.obj(in.get("params")),
      access.username()
    );
    r.hiddenFromHistory = d.kind.equals("SIMPLE_CASE");
    r.name = d.name;
    r.triggerType = "MANUAL";
    return runs.saveAndFlush(r);
  }

  @Transactional
  public Run rerun(Long id) {
    Run old = get(id);
    if (
      Json.arr(Json.map(old.snapshot).get("scenarios")).isEmpty()
    ) throw new IllegalArgumentException(
      "运行没有可重放快照，请从巡检 Job 重新执行"
    );
    for (Object value : Json.arr(Json.map(old.snapshot).get("scenarios"))) {
      Definition current = catalog.get(
        Long.valueOf(Json.str(Json.obj(value).get("id")))
      );
      catalog.requireSupported(
        current,
        EnvironmentCode.parse(old.environmentCode).name()
      );
      Object source = Json.obj(value).get("projectId");
      if (source != null) {
        Long sourceId = Long.valueOf(source.toString());
        catalog.owned(sourceId, null, "PROJECT");
        access.checkExecuteAs(sourceId, access.username());
      }
    }

    for (Object project : Json.arr(
      Json.map(old.snapshot).get("referencedProjects")
    ))
      access.checkExecuteAs(
        Long.valueOf(project.toString()),
        access.username()
      );
    Run r = new Run();
    r.ownerUsername = access.username();
    r.environmentCode = old.environmentCode;
    r.name = old.name;
    r.hiddenFromHistory = old.hiddenFromHistory;
    r.snapshot = old.snapshot;
    r.totalCount = old.totalCount;
    r.timeoutSeconds = old.timeoutSeconds;
    r.triggerType = "RERUN";
    return runs.saveAndFlush(r);
  }

  @Transactional
  public void deleteJob(Long id) {
    InspectionJob j = jobs.locked(id).orElseThrow();
    if (j.activeRunId != null) throw new IllegalArgumentException(
      "请先停止并等待当前运行结束"
    );
    j.enabled = false;
    j.nextFireAt = null;
    j.deleted = true;
  }

  @Transactional
  public Run claim(Long id) {
    Run r = runs.locked(id).orElseThrow();
    if (!r.status.equals("QUEUED")) return null;
    r.status = "RUNNING";
    r.startedAt = Instant.now();
    r.heartbeatAt = Instant.now();
    return r;
  }

  @Transactional
  public void heartbeat(Long id, String results) {
    Run r = runs.locked(id).orElseThrow();
    if (!r.status.equals("RUNNING")) throw new Engine.Halt("INTERRUPTED");
    r.heartbeatAt = Instant.now();
    if (results != null) {
      List<Object> values = Json.list(results);
      reports.save(id, values);
      r.result = Json.write(reports.summary(values));
    }
  }

  @Transactional
  public void finish(
    Long id,
    String status,
    List<Object> results,
    String error
  ) {
    Run r = runs.locked(id).orElseThrow();
    if (!r.status.equals("RUNNING") && !r.status.equals("QUEUED")) return;
    r.status = r.cancelRequested ? "CANCELED" : status;
    for (Object result : results) {
      Map<String, Object> child = Json.obj(result);
      if (
        Set.of("RUNNING", "QUEUED").contains(Json.str(child.get("status")))
      ) child.put("status", r.status);
    }
    reports.save(id, results);
    reports.finishOpenSteps(id, r.status);
    r.result = Json.write(reports.summary(results));
    r.errorSummary =
      error == null ? null : error.substring(0, Math.min(250, error.length()));
    r.finishedAt = Instant.now();
    r.passedCount = (int) results
      .stream()
      .filter(v -> "PASSED".equals(Json.obj(v).get("status")))
      .count();
    r.failedCount = (int) results
      .stream()
      .filter(v -> "FAILED".equals(Json.obj(v).get("status")))
      .count();
    r.skippedCount = Math.max(0, r.totalCount - r.passedCount - r.failedCount);
    if (r.jobId != null) {
      InspectionJob j = jobs.locked(r.jobId).orElseThrow();
      if (Objects.equals(j.activeRunId, id)) j.activeRunId = null;
    }
  }

  @Transactional
  public void cancel(Long id) {
    Run r = runs.locked(id).orElseThrow();
    if (Set.of("RUNNING", "QUEUED").contains(r.status)) {
      r.cancelRequested = true;
      if (r.status.equals("QUEUED")) finish(
        id,
        "CANCELED",
        List.of(),
        "用户取消"
      );
    }
  }

  @Transactional
  public void deleteRun(Long id) {
    access.requireEdit();
    Run run = runs
      .locked(id)
      .orElseThrow(() -> new NoSuchElementException("运行不存在"));
    if (
      !Set.of(
        "PASSED",
        "FAILED",
        "SKIPPED",
        "CANCELED",
        "INTERRUPTED"
      ).contains(run.status)
    ) throw new IllegalArgumentException(
      "排队或执行中的记录不可删除，请先停止并等待运行结束"
    );
    if (
      run.jobId != null &&
      jobs
        .findById(run.jobId)
        .map(job -> Objects.equals(job.activeRunId, id))
        .orElse(false)
    ) throw new IllegalArgumentException(
      "Job 仍关联该运行，请等待运行状态更新后重试"
    );
    reports.deleteDetails(id);
    runs.delete(run);
  }

  @Transactional
  public int deleteRuns(List<Long> ids) {
    access.requireEdit();
    if (
      ids == null ||
      ids.isEmpty() ||
      ids.size() > 100 ||
      ids.stream().anyMatch(id -> id == null || id <= 0)
    ) throw new IllegalArgumentException("请选择 1~100 条有效执行记录");
    SortedSet<Long> unique = new TreeSet<>(ids);
    for (Long id : unique) deleteRun(id);
    return unique.size();
  }

  public Run get(Long id) {
    return runs
      .findById(id)
      .orElseThrow(() -> new NoSuchElementException("运行不存在"));
  }
}
