package ru.bookthemall.backend.domain;

import java.time.Duration;

public record ServiceOffering(long id, String name, int durationMinutes, boolean active) {

  public ServiceOffering {
    if (id <= 0 || name == null || name.isBlank() || durationMinutes <= 0) {
      throw new IllegalArgumentException("Недопустимые данные услуги.");
    }
  }

  public Duration duration() {
    return Duration.ofMinutes(durationMinutes);
  }
}
