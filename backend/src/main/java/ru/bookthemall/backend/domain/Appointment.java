package ru.bookthemall.backend.domain;

import java.time.Instant;
import java.util.Objects;
import ru.bookthemall.backend.errors.InvalidSlotException;

/** Неизменяемое состояние записи с согласованными границами приёма. */
public record Appointment(
    long id,
    long clientId,
    long specialistId,
    long serviceId,
    TimeInterval interval,
    AppointmentStatus status,
    Instant createdAt,
    Instant cancelledAt,
    String requestKey) {

  public Appointment {
    if (id <= 0 || clientId <= 0 || specialistId <= 0 || serviceId <= 0) {
      throw new IllegalArgumentException("Недопустимые идентификаторы записи.");
    }
    Objects.requireNonNull(interval, "Интервал записи обязателен.");
    Objects.requireNonNull(status, "Статус записи обязателен.");
    Objects.requireNonNull(createdAt, "Время создания обязательно.");
    if (requestKey == null || requestKey.isBlank()) {
      throw new IllegalArgumentException("Ключ команды обязателен.");
    }
    if (!createdAt.isBefore(interval.startAt())) {
      throw new IllegalArgumentException("Запись должна быть создана до начала приёма.");
    }
    if ((status == AppointmentStatus.CANCELLED) != (cancelledAt != null)) {
      throw new IllegalArgumentException("Статус и время отмены должны быть согласованы.");
    }
    if (cancelledAt != null
        && (cancelledAt.isBefore(createdAt) || !cancelledAt.isBefore(interval.startAt()))) {
      throw new IllegalArgumentException("Недопустимое время отмены.");
    }
  }

  public static Appointment confirmed(
      long id, long clientId, long specialistId, long serviceId,
      TimeInterval interval, Instant createdAt, String requestKey) {
    return new Appointment(
        id, clientId, specialistId, serviceId, interval,
        AppointmentStatus.CONFIRMED, createdAt, null, requestKey);
  }

  public boolean isConfirmed() {
    return status == AppointmentStatus.CONFIRMED;
  }

  public boolean isFutureConfirmed(Instant now) {
    return isConfirmed() && interval.startAt().isAfter(now);
  }

  public boolean matchesRequest(long specialistId, long serviceId, Instant startAt) {
    return this.specialistId == specialistId
        && this.serviceId == serviceId
        && interval.startAt().equals(startAt);
  }

  public boolean conflictsWith(Appointment other) {
    return specialistId == other.specialistId()
        && isConfirmed()
        && other.isConfirmed()
        && interval.overlaps(other.interval());
  }

  public Appointment cancel(Instant now) {
    Objects.requireNonNull(now, "Время отмены обязательно.");
    if (status == AppointmentStatus.CANCELLED) {
      return this;
    }
    if (!interval.startAt().isAfter(now) || now.isBefore(createdAt)) {
      throw new InvalidSlotException("Недопустимое время отмены записи.");
    }
    return new Appointment(
        id, clientId, specialistId, serviceId, interval,
        AppointmentStatus.CANCELLED, createdAt, now, requestKey);
  }
}
