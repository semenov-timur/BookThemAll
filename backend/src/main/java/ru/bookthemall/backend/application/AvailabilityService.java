package ru.bookthemall.backend.application;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import ru.bookthemall.backend.domain.ServiceOffering;
import ru.bookthemall.backend.domain.Specialist;
import ru.bookthemall.backend.domain.TimeInterval;

/** Чтение доступного каталога и поиск вариантов записи. */
public interface AvailabilityService {

  List<ServiceOffering> listServices();

  List<Specialist> listSpecialists(long serviceId);

  AvailableSlots availableSlots(long specialistId, long serviceId, LocalDate date);

  record AvailableSlots(ZoneId timezone, List<TimeInterval> slots) {

    public AvailableSlots {
      Objects.requireNonNull(timezone, "Часовой пояс обязателен.");
      slots = List.copyOf(slots);
    }
  }
}
