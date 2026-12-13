package com.apiflow;

import jakarta.annotation.PreDestroy;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
  name = "platform.worker-enabled",
  havingValue = "true",
  matchIfMissing = true
)
public class Worker {

  private final RunService service;
  private final Engine engine;
  private final Catalog catalog;
  private final ExecutorService manualPool;
  private final ExecutorService inspectionPool;
  private final Set<Long> manualSubmitted = ConcurrentHashMap.newKeySet();
  private final Set<Long> inspectionSubmitted = ConcurrentHashMap.newKeySet();
  private final int manualThreads;
  private final int inspectionThreads;

  public Worker(
    RunService s,
    Engine e,
    Catalog c,
    @org.springframework.beans.factory.annotation.Value(
      "${platform.manual-execution-threads:4}"
    ) int manualThreads,
    @org.springframework.beans.factory.annotation.Value(
      "${platform.inspection-execution-threads:4}"
    ) int inspectionThreads
  ) {
    if (
      manualThreads < 1 || inspectionThreads < 1
    ) throw new IllegalArgumentException("执行线程数必须大于 0");
    service = s;
    engine = e;
    catalog = c;
    this.manualThreads = manualThreads;
    this.inspectionThreads = inspectionThreads;
    manualPool = Executors.newFixedThreadPool(
      manualThreads,
      namedThreads("apiflow-manual-")
    );
    inspectionPool = Executors.newFixedThreadPool(
      inspectionThreads,
      namedThreads("apiflow-inspection-")
    );
  }

  private static ThreadFactory namedThreads(String prefix) {
    var sequence = new java.util.concurrent.atomic.AtomicInteger();
    return task -> new Thread(task, prefix + sequence.incrementAndGet());
  }

  static boolean inspectionRun(Run run) {
    return (
      run.jobId != null ||
      "SCHEDULED".equals(run.triggerType) ||
      ("RERUN".equals(run.triggerType) &&
        run.snapshot != null &&
        Json.map(run.snapshot).containsKey("job"))
    );
  }

  private void submitQueued(boolean inspectionLane) {
    Set<Long> submitted = inspectionLane
      ? inspectionSubmitted
      : manualSubmitted;
    int capacity = inspectionLane ? inspectionThreads : manualThreads;
    ExecutorService pool = inspectionLane ? inspectionPool : manualPool;
    if (submitted.size() >= capacity) return;
    for (Run r : service.runs().findByStatusOrderByIdAsc("QUEUED")) {
      if (inspectionRun(r) != inspectionLane) continue;
      if (submitted.size() >= capacity) break;
      if (!submitted.add(r.id)) continue;
      try {
        pool.submit(() -> {
          try {
            execute(r.id);
          } finally {
            submitted.remove(r.id);
          }
        });
      } catch (RejectedExecutionException rejected) {
        submitted.remove(r.id);
      }
    }
  }

  @Scheduled(fixedDelay = 1000, scheduler = "manualExecutionScheduler")
  public void dispatchManual() {
    submitQueued(false);
  }

  @Scheduled(fixedDelay = 1000, scheduler = "taskScheduler")
  public void dispatch() {
    submitQueued(true);
    for (InspectionJob j : service.jobs().findAll())
      if (
        j.enabled &&
        j.nextFireAt != null &&
        j.nextFireAt.isBefore(Instant.now())
      ) {
        try {
          service.trigger(j.id, "SCHEDULED", j.nextFireAt, null);
        } catch (Exception e) {
          System.err.println(
            "调度失败 job=" + j.id + " " + e.getClass().getSimpleName()
          );
        }
      }
    for (Run r : service.runs().findByStatusOrderByIdAsc("RUNNING"))
      if (
        r.heartbeatAt != null &&
        r.heartbeatAt.isBefore(Instant.now().minusSeconds(90))
      ) service.finish(
        r.id,
        "INTERRUPTED",
        Json.list(r.result),
        "执行器心跳超时，未自动重跑"
      );
  }

  private void execute(Long id) {
    Run r = service.claim(id);
    if (r == null) return;
    List<Object> results = new ArrayList<>();
    String status = "PASSED";
    String error = "";
    long deadline = System.currentTimeMillis() + r.timeoutSeconds * 1000L;
    try {
      Map<String, Object> snapshot = Json.map(r.snapshot);

      for (Object item : Json.arr(snapshot.get("scenarios"))) {
        if (service.get(id).cancelRequested) {
          status = "CANCELED";
          break;
        }
        if (
          System.currentTimeMillis() > deadline
        ) throw new IllegalStateException("Job 执行超时");
        Map<String, Object> scenario = Json.obj(item);
        Map<String, Object> environment = Json.obj(
          scenario.getOrDefault(
            "executionEnvironment",
            snapshot.get("environment")
          )
        );
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", scenario.get("id"));
        result.put("name", scenario.get("name"));
        result.put("status", "RUNNING");
        results.add(result);
        Engine.Context c = new Engine.Context();
        c.apis = Json.obj(snapshot.get("apis"));
        Map<String, Object> targetEnvironments = new LinkedHashMap<>();
        Json.obj(snapshot.get("stepEnvironments")).forEach((key, value) -> {
          Map<String, Object> target = Json.obj(value);
          Map<String, Object> variables = catalog.decryptEnvironment(target);
          targetEnvironments.put(
            key,
            Map.of(
              "variables",
              variables,
              "services",
              target.get("services"),
              "accounts",
              Json.obj(target.get("authenticationAccounts"))
            )
          );
          Json.obj(target.get("secrets"))
            .keySet()
            .forEach(k ->
              c.sensitive.put(key + ":" + k, Json.str(variables.get(k)))
            );
        });
        c.environments = targetEnvironments;
        c.values.put("env", catalog.decryptEnvironment(environment));
        c.values.put("services", environment.get("services"));
        c.values.put("run", snapshot.get("params"));
        c.values.put(
          "project",
          scenario.getOrDefault(
            "projectVariables",
            snapshot.getOrDefault("project", Map.of())
          )
        );
        c.values.put("vars", new LinkedHashMap<>());
        c.values.put("data", Map.of());
        Json.obj(environment.get("secrets"))
          .keySet()
          .forEach(k ->
            c.sensitive.put(k, Json.str(Json.obj(c.values.get("env")).get(k)))
          );
        c.deadline = Math.min(deadline, System.currentTimeMillis() + 600000);
        c.canceled = () -> service.get(id).cancelRequested;
        long[] last = { 0 };
        c.checkpoint = () -> {
          if (System.currentTimeMillis() - last[0] > 1000) {
            service.heartbeat(id, null);
            last[0] = System.currentTimeMillis();
          }
        };
        c.progress = steps -> {
          result.put("steps", steps);
          service.heartbeat(id, Json.write(results));
        };
        result.putAll(engine.execute(Json.obj(scenario.get("document")), c));
        if (!"PASSED".equals(result.get("status"))) {
          status = Json.str(result.get("status"));
          if (
            Boolean.TRUE.equals(snapshot.get("failFast")) ||
            status.equals("CANCELED")
          ) break;
        }
        service.heartbeat(id, Json.write(results));
      }
    } catch (Exception e) {
      status = e instanceof Engine.Halt h ? h.status : "FAILED";
      error = e.getMessage() == null ? "执行异常" : e.getMessage();
    }
    service.finish(id, status, results, error);
  }

  @PreDestroy
  public void stop() {
    manualPool.shutdownNow();
    inspectionPool.shutdownNow();
  }
}
