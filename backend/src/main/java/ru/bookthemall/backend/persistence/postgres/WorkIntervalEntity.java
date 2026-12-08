package ru.bookthemall.backend.persistence.postgres;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "work_intervals")
public class WorkIntervalEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  @Column(name = "id", nullable = false)
  Long id;

  @Column(name = "specialist_id", nullable = false)
  long specialistId;

  @Column(name = "starts_at", nullable = false)
  Instant startsAt;

  @Column(name = "ends_at", nullable = false)
  Instant endsAt;

  protected WorkIntervalEntity() {}
}
