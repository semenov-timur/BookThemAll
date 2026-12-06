package ru.bookthemall.backend.application;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;

/** Чтение доступного каталога и поиск вариантов записи. */
public interface AvailabilityService {

  List<ServiceView> listServices();

  List<SpecialistView> listSpecialists(long serviceId);

  AvailableSlots availableSlots(long specialistId, long serviceId, LocalDate date);

  record ServiceView(long id, String name, int durationMinutes) {}

  record SpecialistView(long id, String displayName) {}

  record SlotView(OffsetDateTime startAt, OffsetDateTime endAt) {}

  record AvailableSlots(ZoneId timezone, List<SlotView> slots) {

    public AvailableSlots {
      Objects.requireNonNull(timezone, "Часовой пояс обязателен.");
      slots = List.copyOf(slots);
    }
  }
}
