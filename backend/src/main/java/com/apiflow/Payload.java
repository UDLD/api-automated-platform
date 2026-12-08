package com.apiflow;

import jakarta.persistence.*;

@Entity
@Table(name = "execution_payload")
public class Payload {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(unique = true)
  public Long stepRunId;

  @Column(columnDefinition = "LONGTEXT")
  public String document;
}
