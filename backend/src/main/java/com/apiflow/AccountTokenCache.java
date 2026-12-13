package com.apiflow;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "account_token_cache")
public class AccountTokenCache {

  @Id
  public String cacheKey;

  @Column(columnDefinition = "LONGTEXT")
  public String headersCipher;

  public Instant refreshedAt;
  public Instant expiredAt;
  public Instant nextAttemptAt;
  public String lastError;
}
