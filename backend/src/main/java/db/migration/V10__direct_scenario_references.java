package db.migration;

import com.apiflow.Json;
import java.sql.*;
import java.util.*;
import org.flywaydb.core.api.migration.*;

public class V10__direct_scenario_references extends BaseJavaMigration {

  public void migrate(Context context) throws Exception {
    var c = context.getConnection();
    Map<Long, Long> sources = new HashMap<>();
    try (
      var st = c.createStatement();
      var rs = st.executeQuery(
        "SELECT id,document FROM definition WHERE kind='SCENARIO_VERSION'"
      )
    ) {
      while (rs.next()) {
        Object source = Json.map(rs.getString(2)).get("sourceId");
        if (source != null) sources.put(
          rs.getLong(1),
          Long.valueOf(source.toString())
        );
      }
    }
    List<Object[]> updates = new ArrayList<>();
    try (
      var st = c.createStatement();
      var rs = st.executeQuery(
        "SELECT id,scenario_ids,scenario_environments_json FROM inspection_job"
      )
    ) {
      while (rs.next()) {
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        Map<String, Object> environments = new LinkedHashMap<>();
        Map<String, Object> old = Json.map(rs.getString(3));
        for (Object value : Json.list(rs.getString(2))) {
          Long id = Long.valueOf(value.toString()),
            source = sources.getOrDefault(id, id);
          if (
            ids.add(source) && old.containsKey(id.toString())
          ) environments.put(source.toString(), old.get(id.toString()));
        }
        updates.add(new Object[] {
          rs.getLong(1),
          Json.write(ids),
          Json.write(environments),
        });
      }
    }
    try (
      var stmt = c.prepareStatement(
        "UPDATE inspection_job SET scenario_ids=?,scenario_environments_json=?,version=version+1 WHERE id=?"
      )
    ) {
      for (var update : updates) {
        stmt.setString(1, update[1].toString());
        stmt.setString(2, update[2].toString());
        stmt.setLong(3, (Long) update[0]);
        stmt.addBatch();
      }
      stmt.executeBatch();
    }
    try (var stmt = c.createStatement()) {
      stmt.executeUpdate(
        "UPDATE definition SET deleted=TRUE WHERE kind='SCENARIO_VERSION'"
      );
    }
  }
}
