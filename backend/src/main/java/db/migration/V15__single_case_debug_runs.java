package db.migration;

import com.apiflow.Json;
import java.util.*;
import org.flywaydb.core.api.migration.*;

public class V15__single_case_debug_runs extends BaseJavaMigration {

  @Override
  public void migrate(Context context) throws Exception {
    var connection = context.getConnection();
    try (var statement = connection.createStatement()) {
      statement.execute(
        "ALTER TABLE job_run ADD COLUMN hidden_from_history BOOLEAN NOT NULL DEFAULT FALSE"
      );
    }
    List<Long> debugIds = new ArrayList<>();
    try (
      var statement = connection.createStatement();
      var rows = statement.executeQuery(
        "SELECT id,snapshot FROM job_run WHERE job_id IS NULL"
      )
    ) {
      while (rows.next()) {
        String snapshot = rows.getString("snapshot");
        if (snapshot == null || snapshot.isBlank()) continue;
        Map<String, Object> saved = Json.map(snapshot);
        List<Object> cases = Json.arr(saved.get("scenarios"));
        if (
          cases.size() == 1 &&
          !Json.obj(saved.get("job")).containsKey("id") &&
          "SIMPLE_CASE".equals(Json.obj(cases.getFirst()).get("kind"))
        ) debugIds.add(rows.getLong("id"));
      }
    }
    try (
      var update = connection.prepareStatement(
        "UPDATE job_run SET hidden_from_history=TRUE WHERE id=?"
      )
    ) {
      for (Long id : debugIds) {
        update.setLong(1, id);
        update.addBatch();
      }
      update.executeBatch();
    }
    try (var statement = connection.createStatement()) {
      statement.execute(
        "CREATE INDEX ix_run_history ON job_run(hidden_from_history,created_at,id)"
      );
    }
  }
}
