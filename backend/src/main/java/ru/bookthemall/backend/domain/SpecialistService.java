package ru.bookthemall.backend.domain;

public record SpecialistService(long specialistId, long serviceId, boolean active) {

  public SpecialistService {
    if (specialistId <= 0 || serviceId <= 0) {
      throw new IllegalArgumentException("Недопустимые идентификаторы пары специалиста и услуги.");
    }
  }
}
