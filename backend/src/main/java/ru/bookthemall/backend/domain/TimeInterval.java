package ru.bookthemall.backend.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/** Полуоткрытый интервал с положительной продолжительностью. */
public record TimeInterval(Instant startAt, Instant endAt) {

  public TimeInterval {
    Objects.requireNonNull(startAt, "Начало интервала обязательно.");
    Objects.requireNonNull(endAt, "Окончание интервала обязательно.");
    if (!startAt.isBefore(endAt)) {
      throw new IllegalArgumentException("Начало должно предшествовать окончанию.");
    }
  }

  public static TimeInterval startingAt(Instant startAt, Duration duration) {
    Objects.requireNonNull(startAt, "Начало интервала обязательно.");
    Objects.requireNonNull(duration, "Продолжительность обязательна.");
    return new TimeInterval(startAt, startAt.plus(duration));
  }

  public boolean overlaps(TimeInterval other) {
    return startAt.isBefore(other.endAt()) && other.startAt().isBefore(endAt);
  }

  public boolean contains(TimeInterval other) {
    return !other.startAt().isBefore(startAt) && !other.endAt().isAfter(endAt);
  }
}
