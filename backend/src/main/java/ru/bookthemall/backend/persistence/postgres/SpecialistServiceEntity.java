package ru.bookthemall.backend.persistence.postgres;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "specialist_services")
public class SpecialistServiceEntity {

  @EmbeddedId
  SpecialistServiceId id;

  @Column(name = "active", nullable = false)
  boolean active;

  protected SpecialistServiceEntity() {}
}
