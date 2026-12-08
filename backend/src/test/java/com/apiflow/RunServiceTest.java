package com.apiflow;

import static org.junit.jupiter.api.Assertions.*;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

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
class RunServiceTest {

  @Autowired
  Catalog catalog;

  @Autowired
  RunService service;

  @Autowired
  ScheduleGaps gaps;

  Long id(Map<String, Object> resource) {
    return Long.valueOf(resource.get("id").toString());
  }

  InspectionJob job() {
    Long p = id(
      catalog.save(
        null,
        "PROJECT",
        null,
        Map.of("name", "测试", "document", Map.of())
      )
    );
    Long env = TestEnvironments.configure(
      catalog,
      p,
      "Test",
      "http://localhost",
      Map.of()
    );
    Long s = id(
      catalog.save(
        p,
        "SCENARIO",
        null,
        Map.of(
          "name",
          "场景",
          "document",
          Map.of(
            "steps",
            List.of(Map.of("id", "wait", "type", "WAIT", "durationMs", 0))
          )
        )
      )
    );
    Long sv = s;
    return service.save(
      p,
      null,
      Map.of(
        "name",
        "巡检",
        "environmentCode",
        "Test",
        "scenarioIds",
        List.of(sv),
        "scheduleType",
        "INTERVAL",
        "intervalSeconds",
        10,
        "enabled",
        true
      )
    );
  }

  @Test
  void overlapAndIdempotency() {
    var j = job();
    Run a = service.trigger(j.id, "MANUAL", null, "same");
    Run b = service.trigger(j.id, "MANUAL", null, "same");
    assertEquals(a.id, b.id);
    Run skipped = service.trigger(j.id, "MANUAL", null, null);
    assertEquals("SKIPPED", skipped.status);
    service.cancel(a.id);
    Run next = service.trigger(j.id, "MANUAL", null, null);
    assertEquals("QUEUED", next.status);
  }

  @Test
  void concurrentTriggersProduceOneActiveRun() throws Exception {
    var j = job();
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      var a = pool.submit(() -> service.trigger(j.id, "MANUAL", null, null));
      var b = pool.submit(() -> service.trigger(j.id, "MANUAL", null, null));
      Set<String> states = Set.of(a.get().status, b.get().status);
      assertEquals(Set.of("QUEUED", "SKIPPED"), states);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void snapshotSurvivesEnvironmentEdit() {
    var j = job();
    Run r = service.trigger(j.id, "MANUAL", null, null);
    Long scene = Long.valueOf(Json.list(j.scenarioIds).getFirst().toString());
    var env = catalog.environmentForCode(
      catalog.get(scene).projectId,
      j.environmentCode
    );
    catalog.save(
      env.projectId,
      "ENVIRONMENT",
      env.id,
      Map.of(
        "name",
        env.name,
        "version",
        env.version,
        "document",
        Map.of("services", Map.of("default", "http://changed"))
      )
    );
    assertEquals(
      "http://localhost",
      Json.obj(
        Json.obj(Json.map(r.snapshot).get("environment")).get("services")
      ).get("default")
    );
  }

  @Test
  void overdueSchedulesDoNotReplay() {
    var j = job();
    j.nextFireAt = Instant.now().minusSeconds(100);
    service.jobs().saveAndFlush(j);
    var persisted = service.jobs().findById(j.id).orElseThrow();
    assertNull(service.trigger(j.id, "SCHEDULED", persisted.nextFireAt, null));
    assertTrue(
      service
        .jobs()
        .findById(j.id)
        .orElseThrow()
        .nextFireAt.isAfter(Instant.now())
    );
    assertTrue(
      gaps
        .findAll()
        .stream()
        .anyMatch(g -> g.jobId.equals(j.id))
    );
  }

  @Test
  void schemaAssertionsAndLocalReferencePolicy() {
    assertTrue(
      SchemaCheck.matches(
        Map.of("id", 1),
        Map.of("type", "object", "required", List.of("id"))
      )
    );
    assertFalse(
      SchemaCheck.matches(
        Map.of(),
        Map.of("type", "object", "required", List.of("id"))
      )
    );
    assertThrows(IllegalArgumentException.class, () ->
      SchemaCheck.matches(Map.of(), Map.of("$ref", "http://localhost/schema"))
    );
  }
}
