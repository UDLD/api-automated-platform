package com.apiflow;

import jakarta.persistence.LockModeType;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;

public interface Runs
  extends
    JpaRepository<Run, Long>,
    org.springframework.data.jpa.repository.JpaSpecificationExecutor<Run>
{
  Page<Run> findByProjectId(Long projectId, Pageable pageable);
  List<Run> findByStatusOrderByIdAsc(String status);
  Optional<Run> findByProjectIdAndIdempotencyKey(Long projectId, String key);

  Optional<Run> findByJobIdAndIdempotencyKey(Long jobId, String key);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select r from Run r where r.id=:id")
  Optional<Run> locked(Long id);
}
