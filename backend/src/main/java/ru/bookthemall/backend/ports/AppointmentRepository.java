package ru.bookthemall.backend.ports;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import ru.bookthemall.backend.domain.Appointment;
import ru.bookthemall.backend.domain.TimeInterval;

public interface AppointmentRepository {

  Optional<Appointment> findByClientAndRequestKey(long clientId, String requestKey);

  Optional<Appointment> findByIdAndClientId(long appointmentId, long clientId);

  List<Appointment> findByClientId(long clientId);

  List<Appointment> findConfirmedBySpecialistId(long specialistId);

  default List<Appointment> findConfirmedBySpecialistIdAndPeriod(
      long specialistId, Instant from, Instant to) {
    TimeInterval period = new TimeInterval(from, to);
    return findConfirmedBySpecialistId(specialistId).stream()
        .filter(appointment -> appointment.interval().overlaps(period))
        .toList();
  }

  /**
   * Атомарно добавляет новую подтверждённую запись с выделением идентификатора.
   * Проверка занятого ключа предшествует проверке пересечения. При любом конфликте
   * состояние должно оставаться прежним.
   */
  Appointment addConfirmed(
      long clientId, long specialistId, long serviceId,
      TimeInterval interval, Instant createdAt, String requestKey);

  /** Сохраняет отмену, возвращая фактически сохранённое состояние. */
  Appointment saveCancellation(Appointment cancellation);
}
