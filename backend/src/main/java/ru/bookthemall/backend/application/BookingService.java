package ru.bookthemall.backend.application;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import ru.bookthemall.backend.domain.AppointmentStatus;

/** Прикладные операции с записями установленного клиента. */
public interface BookingService {

  CreationResult createAppointment(
      long clientId, long specialistId, long serviceId, Instant startAt, String requestKey);

  List<AppointmentView> listAppointments(long clientId, Scope scope);

  AppointmentView cancelAppointment(long clientId, long appointmentId);

  enum Scope {
    FUTURE,
    HISTORY
  }

  record AppointmentView(
      long id,
      long specialistId,
      String specialistName,
      long serviceId,
      String serviceName,
      OffsetDateTime startAt,
      OffsetDateTime endAt,
      AppointmentStatus status,
      OffsetDateTime createdAt,
      OffsetDateTime cancelledAt) {}

  record CreationResult(AppointmentView appointment, boolean replayed) {

    public CreationResult {
      Objects.requireNonNull(appointment, "Запись обязательна.");
    }
  }
}
