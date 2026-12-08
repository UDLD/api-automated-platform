package com.apiflow;

import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/dashboard")
public class DashboardController {

  private final JdbcTemplate db;
  private final Access access;

  public DashboardController(JdbcTemplate db, Access access) {
    this.db = db;
    this.access = access;
  }

  @GetMapping
  public Map<String, Object> view(
    @RequestParam(defaultValue = "") String caseType,
    @RequestParam(defaultValue = "") String creator,
    @RequestParam(defaultValue = "") String from,
    @RequestParam(defaultValue = "") String to,
    @RequestParam(defaultValue = "") String status,
    @RequestParam(defaultValue = "") String search,
    @RequestParam(defaultValue = "0") int page,
    @RequestParam(defaultValue = "20") int pageSize
  ) {
    access.requireRead();
    if (
      !List.of("", "SIMPLE_CASE", "SCENARIO").contains(caseType) ||
      !List.of(
        "",
        "PASSED",
        "FAILED",
        "UNEXECUTED",
        "CANCELED",
        "INTERRUPTED",
        "SKIPPED"
      ).contains(status) ||
      page < 0 ||
      pageSize < 1 ||
      pageSize > 100
    ) throw new ResponseStatusException(
      HttpStatus.BAD_REQUEST,
      "无效的大盘筛选条件"
    );
    Instant start = parse(from),
      end = parse(to);
    if (
      start != null && end != null && start.isAfter(end)
    ) throw new ResponseStatusException(
      HttpStatus.BAD_REQUEST,
      "开始时间不能晚于结束时间"
    );
    // Rank executions before filtering case creation dates. Hidden manual validations count too.
    List<Map<String, Object>> all = db.query(
      """
      SELECT d.id,d.name,d.kind,d.project_id,d.created_by,d.created_at,p.name project_name,
             latest.run_id,latest.status,latest.error_summary,latest.finished_at,latest.environment_code
      FROM definition d LEFT JOIN definition p ON p.id=d.project_id
      LEFT JOIN (
        SELECT sr.scenario_version_id,sr.run_id,sr.status,sr.error_summary,r.finished_at,r.environment_code,
          ROW_NUMBER() OVER (PARTITION BY sr.scenario_version_id ORDER BY r.created_at DESC,r.id DESC,sr.id DESC) rn
        FROM scenario_run sr JOIN job_run r ON r.id=sr.run_id
        WHERE r.status NOT IN ('QUEUED','RUNNING') AND sr.status NOT IN ('QUEUED','RUNNING')
      ) latest ON latest.scenario_version_id=d.id AND latest.rn=1
      WHERE d.deleted=false AND d.kind IN ('SIMPLE_CASE','SCENARIO')
      ORDER BY d.created_at DESC,d.id DESC
      """,
      (rs, n) -> {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", rs.getLong("id"));
        row.put("name", rs.getString("name"));
        row.put("kind", rs.getString("kind"));
        row.put("projectId", rs.getLong("project_id"));
        row.put("projectName", rs.getString("project_name"));
        row.put(
          "creator",
          Objects.toString(rs.getString("created_by"), "未记录")
        );
        row.put("createdAt", rs.getTimestamp("created_at").toInstant());
        row.put("runId", rs.getObject("run_id"));
        row.put(
          "status",
          Objects.toString(rs.getString("status"), "UNEXECUTED")
        );
        row.put("error", rs.getString("error_summary"));
        row.put("environmentCode", rs.getString("environment_code"));
        row.put(
          "finishedAt",
          rs.getTimestamp("finished_at") == null
            ? null
            : rs.getTimestamp("finished_at").toInstant()
        );
        return row;
      }
    );
    List<String> creators = all
      .stream()
      .map(r -> r.get("creator").toString())
      .distinct()
      .sorted()
      .toList();
    List<Map<String, Object>> scoped = all
      .stream()
      .filter(r -> caseType.isEmpty() || caseType.equals(r.get("kind")))
      .filter(r -> creator.isEmpty() || creator.equals(r.get("creator")))
      .filter(
        r -> start == null || !((Instant) r.get("createdAt")).isBefore(start)
      )
      .filter(r -> end == null || ((Instant) r.get("createdAt")).isBefore(end))
      .toList();
    long passed = count(scoped, "status", "PASSED"),
      failed = count(scoped, "status", "FAILED");
    Map<String, Object> metrics = new LinkedHashMap<>();
    metrics.put(
      "projects",
      db.queryForObject(
        "SELECT COUNT(*) FROM definition WHERE kind='PROJECT' AND deleted=false",
        Long.class
      )
    );
    metrics.put(
      "apis",
      db.queryForObject(
        "SELECT COUNT(*) FROM definition WHERE kind='API' AND deleted=false",
        Long.class
      )
    );
    metrics.put("allCases", all.size());
    metrics.put("cases", scoped.size());
    metrics.put("simpleCases", count(scoped, "kind", "SIMPLE_CASE"));
    metrics.put("scenarios", count(scoped, "kind", "SCENARIO"));
    metrics.put("passed", passed);
    metrics.put("failed", failed);
    metrics.put("unexecuted", count(scoped, "status", "UNEXECUTED"));
    metrics.put(
      "other",
      scoped.size() - passed - failed - count(scoped, "status", "UNEXECUTED")
    );
    metrics.put(
      "successRate",
      passed + failed == 0
        ? null
        : Math.round((passed * 1000.0) / (passed + failed)) / 10.0
    );
    List<Map<String, Object>> people = new ArrayList<>();
    scoped
      .stream()
      .map(r -> r.get("creator").toString())
      .distinct()
      .sorted()
      .forEach(person -> {
        var rows = scoped
          .stream()
          .filter(r -> person.equals(r.get("creator")))
          .toList();
        people.add(
          Map.of(
            "creator",
            person,
            "total",
            rows.size(),
            "simpleCases",
            count(rows, "kind", "SIMPLE_CASE"),
            "scenarios",
            count(rows, "kind", "SCENARIO"),
            "failed",
            count(rows, "status", "FAILED")
          )
        );
      });
    people.sort(
      Comparator.comparingLong(r -> -((Number) r.get("total")).longValue())
    );
    String term = search.trim().toLowerCase(Locale.ROOT);
    var items = scoped
      .stream()
      .filter(r -> status.isEmpty() || status.equals(r.get("status")))
      .filter(r ->
        r.get("name").toString().toLowerCase(Locale.ROOT).contains(term)
      )
      .sorted(
        Comparator.<Map<String, Object>, Boolean>comparing(
          r -> !"FAILED".equals(r.get("status"))
        ).thenComparing(
          r -> ((Number) r.get("id")).longValue(),
          Comparator.reverseOrder()
        )
      )
      .toList();
    return Map.of(
      "metrics",
      metrics,
      "creators",
      creators,
      "people",
      people,
      "items",
      items
        .stream()
        .skip((long) page * pageSize)
        .limit(pageSize)
        .toList(),
      "total",
      items.size(),
      "updatedAt",
      Instant.now()
    );
  }

  private long count(
    List<Map<String, Object>> rows,
    String field,
    String value
  ) {
    return rows
      .stream()
      .filter(r -> value.equals(r.get(field)))
      .count();
  }

  private Instant parse(String value) {
    try {
      return value.isBlank() ? null : Instant.parse(value);
    } catch (Exception e) {
      throw new ResponseStatusException(
        HttpStatus.BAD_REQUEST,
        "时间须为 ISO 8601 格式"
      );
    }
  }
}
