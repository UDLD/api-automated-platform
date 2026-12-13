package com.apiflow;

import jakarta.persistence.*;

@Entity
@Table(name = "environment_account")
public class EnvironmentAccount {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  public Long environmentId;
  public String name;

  @Column(columnDefinition = "LONGTEXT")
  public String configCipher;

  public String cacheKey;
  public boolean deleted;

  @Version
  public Long version;
}
