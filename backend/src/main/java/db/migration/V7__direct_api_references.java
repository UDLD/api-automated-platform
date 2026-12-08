package db.migration;

import com.apiflow.Catalog;
import com.apiflow.Json;
import java.sql.*;
import java.util.*;
import org.flywaydb.core.api.migration.*;

/** Convert editable definitions only. Historical run snapshots retain their original request configuration. */
public class V7__direct_api_references extends BaseJavaMigration {

  public void migrate(Context context) throws Exception {
    Connection c = context.getConnection();
    Map<Long, Long> aliases = new HashMap<>(),
      projects = new HashMap<>();
    try (
      var st = c.createStatement();
      var rs = st.executeQuery(
        "SELECT id,project_id,kind,document FROM definition WHERE kind IN ('API','API_VERSION')"
      )
    ) {
      while (rs.next()) {
        Long id = rs.getLong(1);
        projects.put(id, rs.getLong(2));
        if (rs.getString(3).equals("API_VERSION")) {
          Object source = Json.map(rs.getString(4)).get("sourceId");
          if (source != null) aliases.put(id, Long.valueOf(source.toString()));
        }
      }
    }
    List<Object[]> updates = new ArrayList<>();
    try (
      var st = c.createStatement();
      var rs = st.executeQuery(
        "SELECT id,document FROM definition WHERE kind IN ('SCENARIO','SCENARIO_VERSION')"
      )
    ) {
      while (rs.next()) {
        Map<String, Object> doc = Json.map(rs.getString(2));
        Catalog.visitHttp(doc, step -> {
          Object old = step.remove("apiVersionId");
          if (old != null) {
            Long id = Long.valueOf(old.toString());
            Long source = aliases.getOrDefault(id, id);
            step.put("apiId", source);
            step.put("projectId", projects.get(id));
          }
        });
        updates.add(new Object[] { rs.getLong(1), Json.write(doc) });
      }
    }
    try (
      var stmt = c.prepareStatement(
        "UPDATE definition SET document=? WHERE id=?"
      )
    ) {
      for (Object[] update : updates) {
        stmt.setString(1, update[1].toString());
        stmt.setLong(2, (Long) update[0]);
        stmt.addBatch();
      }
      stmt.executeBatch();
    }
  }
}
