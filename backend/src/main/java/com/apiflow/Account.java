package com.apiflow;

import jakarta.persistence.*;

@Entity
@Table(name = "platform_account")
public class Account {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(unique = true, nullable = false)
  public String username;

  @Column(nullable = false)
  @com.fasterxml.jackson.annotation.JsonIgnore
  public String passwordHash;

  @Column(nullable = false, length = 32)
  public String role = "VIEWER";

  @Column(nullable = false)
  public boolean enabled = true;

  @Version
  public Long version;
}
