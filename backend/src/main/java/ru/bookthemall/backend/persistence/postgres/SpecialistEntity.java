package ru.bookthemall.backend.persistence.postgres;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "specialists")
public class SpecialistEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  @Column(name = "id", nullable = false)
  Long id;

  @Column(name = "display_name", nullable = false, columnDefinition = "text")
  String displayName;

  @Column(name = "active", nullable = false)
  boolean active;

  protected SpecialistEntity() {}
}
