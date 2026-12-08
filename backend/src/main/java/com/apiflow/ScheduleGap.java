package com.apiflow;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "schedule_gap")
public class ScheduleGap {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  public Long jobId;
  public Instant missedFrom;
  public Instant missedTo;
  public long missedCount;
}
