package ru.bookthemall.backend.domain;

public record Specialist(long id, String displayName, boolean active) {

  public Specialist {
    if (id <= 0 || displayName == null || displayName.isBlank()) {
      throw new IllegalArgumentException("Недопустимые данные специалиста.");
    }
  }
}
