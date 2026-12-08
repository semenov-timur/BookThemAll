package ru.bookthemall.backend.persistence.postgres;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "appointments")
public class AppointmentEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  @Column(name = "id", nullable = false)
  Long id;

  @Column(name = "client_id", nullable = false)
  long clientId;

  @Column(name = "specialist_id", nullable = false)
  long specialistId;

  @Column(name = "service_id", nullable = false)
  long serviceId;

  @Column(name = "starts_at", nullable = false)
  Instant startsAt;

  @Column(name = "ends_at", nullable = false)
  Instant endsAt;

  @Column(name = "status", nullable = false, columnDefinition = "text")
  String status;

  @Column(name = "created_at", nullable = false)
  Instant createdAt;

  @Column(name = "cancelled_at")
  Instant cancelledAt;

  @Column(name = "request_key", nullable = false, length = 128)
  String requestKey;

  protected AppointmentEntity() {}
}
