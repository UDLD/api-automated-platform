package com.apiflow;

import jakarta.persistence.LockModeType;
import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface Jobs extends JpaRepository<InspectionJob, Long> {
  List<InspectionJob> findByProjectIdOrderByIdDesc(Long projectId);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select j from InspectionJob j where j.id=:id")
  Optional<InspectionJob> locked(Long id);
}
