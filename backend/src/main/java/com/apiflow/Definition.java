package com.apiflow;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "definition")
public class Definition {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  public Long projectId;

  public boolean deleted;
  public String environmentCode;

  @Column(nullable = false)
  public String kind;

  @Column(nullable = false)
  public String name;

  @Column(nullable = false, columnDefinition = "LONGTEXT")
  public String document;

  public Instant createdAt = Instant.now();

  public String createdBy;
  public String updatedBy;
  public Instant updatedAt;

  @Version
  public Long version;
}
