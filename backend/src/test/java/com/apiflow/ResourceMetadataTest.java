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
class ResourceMetadataTest {

  @Autowired
  Catalog catalog;

  @Autowired
  RunService service;

  @Autowired
  Accounts accounts;

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  void login(String name) {
    SecurityContextHolder.getContext().setAuthentication(
      UsernamePasswordAuthenticationToken.authenticated(name, "", List.of())
    );
  }

  Long id(Map<String, Object> row) {
    return ((Number) row.get("id")).longValue();
  }

  String editor() {
    Account a = new Account();
    a.username = "metadata_" + UUID.randomUUID();
    a.role = "PROJECT_ADMIN";
    a.passwordHash = "{noop}test-password";
    accounts.saveAndFlush(a);
    return a.username;
  }

  @Test
  void definitionsKeepOriginalCreatorAndIgnoreSuppliedAuditFields() {
    login("admin");
    Map<String, Object> project = catalog.save(
      null,
      "PROJECT",
      null,
      Map.of("name", "metadata", "document", Map.of(), "createdBy", "forged")
    );
    assertEquals("admin", project.get("createdBy"));
    Long p = id(project);
    for (String kind : List.of("PROJECT", "API", "SCENARIO")) {
      login("admin");
      Map<String, Object> document = switch (kind) {
        case "API" -> Map.of(
          "method",
          "GET",
          "path",
          "/metadata",
          "service",
          "default"
        );
        case "SCENARIO" -> Map.of(
          "steps",
          List.of(
            Map.of(
              "id",
              "set",
              "type",
              "SET_VARIABLE",
              "name",
              "value",
              "value",
              true
            )
          )
        );
        default -> Map.of();
      };
      Long scope = kind.equals("PROJECT") ? null : p;
      Map<String, Object> row = kind.equals("PROJECT")
        ? project
        : catalog.save(
            scope,
            kind,
            null,
            Map.of("name", kind, "document", document)
          );
      String createdAt = (String) row.get("createdAt");
      String actor = editor();
      login(actor);
      Map<String, Object> input = new HashMap<>();
      input.put("name", kind + " changed");
      input.put("document", document);
      input.put("version", row.getOrDefault("revision", row.get("version")));
      input.put("createdBy", "forged");
      input.put("updatedBy", "forged");
      input.put("createdAt", "2000-01-01T00:00:00Z");
      Map<String, Object> changed = catalog.save(scope, kind, id(row), input);
      assertEquals("admin", changed.get("createdBy"));
      assertEquals(createdAt, changed.get("createdAt"));
      assertEquals(actor, changed.get("updatedBy"));
      assertFalse(
        Instant.parse((String) changed.get("updatedAt")).isBefore(
          Instant.parse(createdAt)
        )
      );
      Map<String, Object> copied = catalog.save(scope, kind, null, input);
      assertEquals(actor, copied.get("createdBy"));
      assertEquals(actor, copied.get("updatedBy"));
    }
  }

  @Test
  void jobChangesRecordActorButKeepCreationMetadata() {
    login("admin");
    Long p = id(
      catalog.save(
        null,
        "PROJECT",
        null,
        Map.of("name", "job metadata", "document", Map.of())
      )
    );
    TestEnvironments.configure(
      catalog,
      p,
      "Test",
      "http://localhost",
      Map.of()
    );
    Long scene = id(
      catalog.save(
        p,
        "SCENARIO",
        null,
        Map.of(
          "name",
          "metadata scene",
          "document",
          Map.of(
            "steps",
            List.of(
              Map.of(
                "id",
                "set",
                "type",
                "SET_VARIABLE",
                "name",
                "value",
                "value",
                true
              )
            )
          )
        )
      )
    );
    Map<String, Object> input = new HashMap<>(
      Map.of(
        "name",
        "metadata job",
        "scenarioIds",
        List.of(scene),
        "environmentCode",
        "Test",
        "scheduleType",
        "INTERVAL",
        "intervalSeconds",
        300,
        "enabled",
        false,
        "createdBy",
        "forged"
      )
    );
    InspectionJob job = service.save(null, null, input);
    Instant createdAt = job.createdAt;
    assertEquals("admin", job.createdBy);
    assertEquals("admin", job.updatedBy);
    String actor = editor();
    login(actor);
    input.put("version", job.version);
    input.put("updatedBy", "forged");
    job = service.save(null, job.id, input);
    assertEquals("admin", job.createdBy);
    assertEquals(createdAt, job.createdAt);
    assertEquals(actor, job.updatedBy);
    login("admin");
    job = service.enabled(job.id, false);
    assertEquals("admin", job.updatedBy);
    assertEquals(createdAt, job.createdAt);
    assertFalse(job.updatedAt.isBefore(createdAt));
  }
}
