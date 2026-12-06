package ru.bookthemall.backend.domain;

import java.time.Duration;
import java.util.Objects;

public record WorkInterval(long id, long specialistId, TimeInterval interval) {

  public WorkInterval {
    if (id <= 0 || specialistId <= 0) {
      throw new IllegalArgumentException("Недопустимые идентификаторы рабочего интервала.");
    }
    Objects.requireNonNull(interval, "Рабочий интервал обязателен.");
  }

  public boolean allows(TimeInterval requested, int stepMinutes) {
    if (stepMinutes <= 0) {
      throw new IllegalArgumentException("Шаг записи должен быть положительным.");
    }
    if (!interval.contains(requested)) {
      return false;
    }
    Duration offset = Duration.between(interval.startAt(), requested.startAt());
    return offset.getNano() == 0 && offset.getSeconds() % (60L * stepMinutes) == 0;
  }
}
