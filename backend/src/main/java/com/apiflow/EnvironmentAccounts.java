package com.apiflow;

import jakarta.persistence.LockModeType;
import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface EnvironmentAccounts
  extends JpaRepository<EnvironmentAccount, Long>
{
  List<EnvironmentAccount> findByEnvironmentIdAndDeletedFalseOrderByIdAsc(
    Long environmentId
  );
  Optional<EnvironmentAccount> findByEnvironmentIdAndName(
    Long environmentId,
    String name
  );

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select a from EnvironmentAccount a where a.id=:id")
  Optional<EnvironmentAccount> locked(Long id);
}
