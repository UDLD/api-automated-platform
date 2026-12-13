package com.apiflow;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountTokenCaches
  extends JpaRepository<AccountTokenCache, String> {}
