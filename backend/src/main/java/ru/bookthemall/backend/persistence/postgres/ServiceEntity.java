package ru.bookthemall.backend.persistence.postgres;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "services")
public class ServiceEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  @Column(name = "id", nullable = false)
  Long id;

  @Column(name = "name", nullable = false, columnDefinition = "text")
  String name;

  @Column(name = "duration_minutes", nullable = false)
  int durationMinutes;

  @Column(name = "active", nullable = false)
  boolean active;

  protected ServiceEntity() {}
}
