package com.apiflow;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

@SpringBootTest(
  properties = {
    "spring.datasource.url=jdbc:h2:mem:integration;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "platform.password=test-password",
    "platform.secret-key=test-encryption-key-with-more-than-32-characters",
    "platform.allowed-hosts=localhost",
    "platform.worker-enabled=false",
  }
)
class LiveExecutionReportTest {

  @Autowired
  ReportStore reports;

  @Autowired
  Runs runs;

  @Autowired
  StepResults steps;

  @Autowired
  Payloads payloads;

  Long run() {
    Run r = new Run();
    r.name = "live test";
    r.status = "RUNNING";
    r.snapshot = "{}";
    return runs.saveAndFlush(r).id;
  }

  Map<String, Object> result(String key, String status) {
    return Map.of(
      "id",
      123,
      "name",
      "live scenario",
      "status",
      status,
      "steps",
      List.of(
        Map.of(
          "id",
          "wait",
          "type",
          "WAIT",
          "key",
          key,
          "status",
          status,
          "durationMs",
          1
        )
      )
    );
  }

  @Test
  void liveStepUpdatesSameRowAndStoresPayloadOnlyWhenFinished() {
    Long run = run();
    String key = UUID.randomUUID().toString();
    reports.save(run, List.of(result(key, "RUNNING")));
    StepResult live = steps.findByStepKey(key).orElseThrow();
    assertEquals("RUNNING", live.status);
    assertTrue(payloads.findByStepRunId(live.id).isEmpty());
    assertEquals(Map.of("pending", true), reports.payload(live.id));
    reports.save(run, List.of(result(key, "PASSED")));
    StepResult done = steps.findByStepKey(key).orElseThrow();
    assertEquals(live.id, done.id);
    assertEquals("PASSED", done.status);
    assertTrue(payloads.findByStepRunId(done.id).isPresent());
    reports.save(run, List.of(result(key, "PASSED")));
    assertEquals("PASSED", steps.findByStepKey(key).orElseThrow().status);
  }

  @Test
  void interruptedRunDoesNotLeaveRunningNodesInReport() {
    Long run = run();
    String key = UUID.randomUUID().toString();
    reports.save(run, List.of(result(key, "RUNNING")));
    reports.finishOpenSteps(run, "INTERRUPTED");
    Map<String, Object> scene = Json.obj(reports.detail(run).getFirst());
    assertEquals(
      "INTERRUPTED",
      Json.obj(Json.arr(scene.get("steps")).getFirst()).get("status")
    );
  }

  @Test
  void flowEndpointMetadataExcludesCredentialsAndRequestBody() {
    Map<String, Object> http = Map.of(
      "id",
      "http",
      "type",
      "HTTP",
      "apiId",
      22,
      "overrides",
      Map.of("headers", Map.of("Authorization", "private-header"))
    );
    Map<String, Object> branch = Map.of(
      "id",
      "branch",
      "type",
      "IF",
      "condition",
      Map.of("operator", "EQ", "left", "private-condition", "right", true),
      "then",
      List.of(http)
    );
    Map<String, Object> document = Map.of(
      "variables",
      Map.of("password", "private-value"),
      "steps",
      List.of(branch)
    );
    Map<String, Object> snap = Map.of(
      "environment",
      Map.of("secrets", Map.of("token", "secret-value")),
      "scenarios",
      List.of(
        Map.of(
          "id",
          123,
          "name",
          "frozen",
          "kind",
          "SCENARIO",
          "document",
          document
        )
      )
    );
    Map<String, Object> flow = RunFlow.view(Json.write(snap));
    String output = Json.write(flow);
    assertTrue(output.contains("frozen"));
    assertTrue(output.contains("http"));
    for (String secret : List.of(
      "secret-value",
      "private-value",
      "private-condition",
      "private-header",
      "overrides"
    ))
      assertFalse(output.contains(secret));
  }

  @Test
  void enginePublishesRunningBeforeCompletingStep() {
    Engine.Context context = new EngineTest().context();
    List<String> statuses = new ArrayList<>();
    context.progress = list ->
      statuses.add(Json.str(list.getFirst().get("status")));
    Map<String, Object> result = new Engine(
      new TargetPolicy("localhost")
    ).execute(
      Map.of(
        "steps",
        List.of(Map.of("id", "wait", "type", "WAIT", "durationMs", 1))
      ),
      context
    );
    assertEquals("RUNNING", statuses.getFirst());
    assertEquals("PASSED", statuses.getLast());
    assertEquals("PASSED", result.get("status"));
  }
}
