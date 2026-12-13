package com.apiflow;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;

class WorkerIsolationTest {

  RunService service;
  Runs runs;
  Engine engine;
  Catalog catalog;
  Worker worker;
  final List<CountDownLatch> releases = new ArrayList<>();

  @BeforeEach
  void setup() {
    service = mock(RunService.class);
    runs = mock(Runs.class);
    engine = mock(Engine.class);
    catalog = mock(Catalog.class);
    Jobs jobs = mock(Jobs.class);
    when(service.jobs()).thenReturn(jobs);
    when(jobs.findAll()).thenReturn(List.of());
    when(service.runs()).thenReturn(runs);
    when(runs.findByStatusOrderByIdAsc("RUNNING")).thenReturn(List.of());
    when(catalog.decryptEnvironment(anyMap())).thenReturn(Map.of());
    worker = new Worker(service, engine, catalog, 1, 1);
  }

  @AfterEach
  void stop() {
    releases.forEach(CountDownLatch::countDown);
    worker.stop();
  }

  Run run(long id, boolean job) {
    Run r = new Run();
    r.id = id;
    r.jobId = job ? 99L : null;
    r.triggerType = "MANUAL";
    r.snapshot = Json.write(
      Map.of(
        "scenarios",
        List.of(
          Map.of(
            "id",
            id,
            "name",
            "case",
            "document",
            Map.of("marker", id),
            "executionEnvironment",
            Map.of("secrets", Map.of(), "services", Map.of())
          )
        ),
        "apis",
        Map.of(),
        "params",
        Map.of()
      )
    );
    when(service.claim(id)).thenReturn(r);
    when(service.get(id)).thenReturn(r);
    return r;
  }

  @Test
  void inspectionBacklogDoesNotPreventManualExecutionAndRespectsBothLimits() throws Exception {
    Run job = run(1, true),
      jobWaiting = run(2, true),
      manual = run(3, false),
      manualWaiting = run(4, false);
    var inspectionStarted = new CountDownLatch(1);
    var manualStarted = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    releases.add(release);
    List<String> names = new CopyOnWriteArrayList<>();
    when(engine.execute(anyMap(), any())).thenAnswer(invocation -> {
      long id = (
        (Number) ((Map<?, ?>) invocation.getArgument(0)).get("marker")
      ).longValue();
      names.add(Thread.currentThread().getName());
      if (id == 1) inspectionStarted.countDown();
      else if (id == 3) manualStarted.countDown();
      release.await(5, TimeUnit.SECONDS);
      return Map.of("status", "PASSED", "steps", List.of());
    });
    when(runs.findByStatusOrderByIdAsc("QUEUED")).thenReturn(
      List.of(job, jobWaiting)
    );
    worker.dispatchManual();
    worker.dispatch();
    assertTrue(inspectionStarted.await(2, TimeUnit.SECONDS));
    when(runs.findByStatusOrderByIdAsc("QUEUED")).thenReturn(
      List.of(job, jobWaiting, manual, manualWaiting)
    );
    worker.dispatchManual();
    worker.dispatch();
    assertTrue(
      manualStarted.await(2, TimeUnit.SECONDS),
      "Manual engine must start while inspection remains blocked"
    );
    worker.dispatchManual();
    worker.dispatch();
    verify(service, times(1)).claim(1L);
    verify(service, times(1)).claim(3L);
    verify(service, never()).claim(2L);
    verify(service, never()).claim(4L);
    assertTrue(names.stream().anyMatch(n -> n.startsWith("apiflow-manual-")));
    assertTrue(
      names.stream().anyMatch(n -> n.startsWith("apiflow-inspection-"))
    );
    release.countDown();
    verify(service, timeout(2000)).finish(
      eq(1L),
      eq("PASSED"),
      anyList(),
      anyString()
    );
    verify(service, timeout(2000)).finish(
      eq(3L),
      eq("PASSED"),
      anyList(),
      anyString()
    );
  }

  @Test
  void manualBacklogDoesNotPreventInspectionExecution() throws Exception {
    Run manual = run(1, false),
      waiting = run(2, false),
      job = run(3, true);
    var manualStarted = new CountDownLatch(1);
    var inspectionStarted = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    releases.add(release);
    when(engine.execute(anyMap(), any())).thenAnswer(invocation -> {
      long id = (
        (Number) ((Map<?, ?>) invocation.getArgument(0)).get("marker")
      ).longValue();
      if (id == 1) manualStarted.countDown();
      else if (id == 3) inspectionStarted.countDown();
      release.await(5, TimeUnit.SECONDS);
      return Map.of("status", "PASSED", "steps", List.of());
    });
    when(runs.findByStatusOrderByIdAsc("QUEUED")).thenReturn(
      List.of(manual, waiting, job)
    );
    worker.dispatchManual();
    worker.dispatch();
    assertTrue(manualStarted.await(2, TimeUnit.SECONDS));
    assertTrue(inspectionStarted.await(2, TimeUnit.SECONDS));
    verify(service, never()).claim(2L);
  }

  @Test
  void slowJobSchedulingDoesNotBlockManualDispatch() throws Exception {
    Run manual = run(8, false);
    when(runs.findByStatusOrderByIdAsc("QUEUED")).thenReturn(List.of(manual));
    InspectionJob job = new InspectionJob();
    job.id = 99L;
    job.enabled = true;
    job.nextFireAt = java.time.Instant.now().minusSeconds(1);
    when(service.jobs().findAll()).thenReturn(List.of(job));
    var scheduling = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    var manualStarted = new CountDownLatch(1);
    releases.add(release);
    when(service.trigger(eq(99L), eq("SCHEDULED"), any(), isNull())).thenAnswer(
      call -> {
        scheduling.countDown();
        release.await(5, TimeUnit.SECONDS);
        return null;
      }
    );
    when(engine.execute(anyMap(), any())).thenAnswer(call -> {
      manualStarted.countDown();
      return Map.of("status", "PASSED", "steps", List.of());
    });
    Thread background = new Thread(worker::dispatch);
    background.start();
    try {
      assertTrue(scheduling.await(2, TimeUnit.SECONDS));
      worker.dispatchManual();
      assertTrue(manualStarted.await(2, TimeUnit.SECONDS));
    } finally {
      release.countDown();
      background.join(2000);
    }
  }

  @Test
  void jobManualTriggerAndJobSnapshotRerunStayInInspectionLane() {
    Run r = new Run();
    r.triggerType = "MANUAL";
    r.snapshot = "{}";
    assertFalse(Worker.inspectionRun(r));
    r.hiddenFromHistory = true;
    assertFalse(Worker.inspectionRun(r));
    r.jobId = 7L;
    assertTrue(Worker.inspectionRun(r));
    r.jobId = null;
    r.triggerType = "RERUN";
    r.snapshot = "{\"job\":{\"id\":7}}";
    assertTrue(Worker.inspectionRun(r));
    r.snapshot = "{\"scenarios\":[]}";
    assertFalse(Worker.inspectionRun(r));
    r.triggerType = "SCHEDULED";
    assertTrue(Worker.inspectionRun(r));
  }

  @Test
  void rejectsInvalidPoolSizes() {
    assertThrows(IllegalArgumentException.class, () ->
      new Worker(service, engine, catalog, 0, 1)
    );
    assertThrows(IllegalArgumentException.class, () ->
      new Worker(service, engine, catalog, 1, -1)
    );
  }
}
