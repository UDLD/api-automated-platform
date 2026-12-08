package com.apiflow;

import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;

public interface Accounts extends JpaRepository<Account, Long> {
  Optional<Account> findByUsername(String username);
}
