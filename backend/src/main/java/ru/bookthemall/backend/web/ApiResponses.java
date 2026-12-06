package ru.bookthemall.backend.web;

import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import ru.bookthemall.backend.application.AvailabilityService.AvailableSlots;
import ru.bookthemall.backend.application.BookingService.AppointmentView;
import ru.bookthemall.backend.domain.AppointmentStatus;

/** HTTP-представления с ISO-строками, согласованными с контрактом. */
public final class ApiResponses {

  private ApiResponses() {}

  public record SlotResponse(String startAt, String endAt) {}

  public record SlotsResponse(String timezone, List<SlotResponse> slots) {

    static SlotsResponse from(AvailableSlots available) {
      return new SlotsResponse(available.timezone().getId(), available.slots().stream()
          .map(slot -> new SlotResponse(format(slot.startAt()), format(slot.endAt())))
          .toList());
    }
  }

  public record AppointmentResponse(
      long id,
      long specialistId,
      String specialistName,
      long serviceId,
      String serviceName,
      String startAt,
      String endAt,
      AppointmentStatus status,
      String createdAt,
      String cancelledAt) {

    static AppointmentResponse from(AppointmentView view) {
      return new AppointmentResponse(view.id(), view.specialistId(), view.specialistName(),
          view.serviceId(), view.serviceName(), format(view.startAt()), format(view.endAt()),
          view.status(), format(view.createdAt()),
          view.cancelledAt() == null ? null : format(view.cancelledAt()));
    }
  }

  public record HealthResponse(String status) {}

  public record ErrorResponse(String code, String message) {}

  private static String format(OffsetDateTime time) {
    return time.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
  }
}
