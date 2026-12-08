package db.migration;

import com.apiflow.*;
import java.util.*;
import org.flywaydb.core.api.migration.*;

public class V12__initialize_fixed_environments extends BaseJavaMigration {

  public void migrate(Context context) throws Exception {
    var c = context.getConnection();
    List<Long> projects = new ArrayList<>();
    try (
      var s = c.createStatement();
      var rs = s.executeQuery(
        "SELECT id FROM definition WHERE kind='PROJECT' AND deleted=FALSE"
      )
    ) {
      while (rs.next()) projects.add(rs.getLong(1));
    }
    try (
      var stmt = c.prepareStatement(
        "INSERT INTO definition(project_id,kind,name,document,created_at,version,deleted,environment_code) VALUES (?,'ENVIRONMENT',?,?,CURRENT_TIMESTAMP,0,FALSE,?)"
      )
    ) {
      for (Long project : projects)
        for (var code : EnvironmentCode.values()) {
          stmt.setLong(1, project);
          stmt.setString(2, code.label());
          stmt.setString(
            3,
            Json.write(
              Map.of(
                "code",
                code.name(),
                "services",
                Map.of(),
                "variables",
                Map.of(),
                "secrets",
                Map.of()
              )
            )
          );
          stmt.setString(4, code.name());
          stmt.addBatch();
        }
      stmt.executeBatch();
    }
  }
}
