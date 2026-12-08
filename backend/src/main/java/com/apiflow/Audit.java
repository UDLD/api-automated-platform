package com.apiflow;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "audit_log")
public class Audit {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  public String username;
  public String action;
  public String resource;
  public Instant createdAt = Instant.now();
}
