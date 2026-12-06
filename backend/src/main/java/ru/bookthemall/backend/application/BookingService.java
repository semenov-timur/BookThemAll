package ru.bookthemall.backend.application;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import ru.bookthemall.backend.domain.Appointment;

/** Прикладные операции с записями установленного клиента. */
public interface BookingService {

  CreationResult createAppointment(
      long clientId, long specialistId, long serviceId, Instant startAt, String requestKey);

  List<Appointment> listAppointments(long clientId, Scope scope);

  Appointment cancelAppointment(long clientId, long appointmentId);

  enum Scope {
    FUTURE,
    HISTORY
  }

  record CreationResult(Appointment appointment, boolean replayed) {

    public CreationResult {
      Objects.requireNonNull(appointment, "Запись обязательна.");
    }
  }
}
