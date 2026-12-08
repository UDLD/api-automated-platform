package com.apiflow;

import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;

public interface Definitions extends JpaRepository<Definition, Long> {
  List<Definition> findByProjectIdAndKindOrderByIdDesc(
    Long projectId,
    String kind
  );
  List<Definition> findByKindOrderByIdDesc(String kind);
  Optional<Definition> findByProjectIdAndKindAndEnvironmentCodeAndDeletedFalse(
    Long projectId,
    String kind,
    String environmentCode
  );
}
