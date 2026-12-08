package db.migration;

import com.apiflow.Json;
import java.sql.*;
import java.util.*;
import org.flywaydb.core.api.migration.*;

public class V9__migrate_global_jobs extends BaseJavaMigration {

  public void migrate(Context context) throws Exception {
    var c = context.getConnection();
    List<Object[]> updates = new ArrayList<>();
    try (
      var st = c.createStatement();
      var rs = st.executeQuery(
        "SELECT id,scenario_ids,environment_id FROM inspection_job"
      )
    ) {
      while (rs.next()) {
        Map<String, Object> envs = new LinkedHashMap<>();
        for (Object id : Json.list(rs.getString(2)))
          envs.put(id.toString(), rs.getObject(3));
        updates.add(new Object[] { rs.getLong(1), Json.write(envs) });
      }
    }
    try (
      var s = c.prepareStatement(
        "UPDATE inspection_job SET scenario_environments_json=?,project_id=NULL,environment_id=NULL WHERE id=?"
      )
    ) {
      for (var row : updates) {
        s.setString(1, row[1].toString());
        s.setLong(2, (Long) row[0]);
        s.addBatch();
      }
      s.executeBatch();
    }
    c.createStatement().executeUpdate(
      "UPDATE job_run r SET owner_username=(SELECT j.owner_username FROM inspection_job j WHERE j.id=r.job_id)"
    );
    c.createStatement().executeUpdate("UPDATE job_run SET project_id=NULL");
  }
}
