package ru.bookthemall.backend.application;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
import ru.bookthemall.backend.domain.Appointment;
import ru.bookthemall.backend.domain.ServiceOffering;
import ru.bookthemall.backend.domain.Specialist;
import ru.bookthemall.backend.domain.SpecialistService;
import ru.bookthemall.backend.domain.TimeInterval;
import ru.bookthemall.backend.domain.WorkInterval;
import ru.bookthemall.backend.errors.AppointmentNotFoundException;
import ru.bookthemall.backend.errors.IdempotencyConflictException;
import ru.bookthemall.backend.errors.InvalidSlotException;
import ru.bookthemall.backend.errors.SlotTakenException;
import ru.bookthemall.backend.ports.AppointmentRepository;
import ru.bookthemall.backend.ports.BookingTransaction;
import ru.bookthemall.backend.ports.CatalogRepository;
import ru.bookthemall.backend.ports.WorkIntervalRepository;

/** Прикладные правила записи, независимые от способа хранения. */
public final class BookingApplicationService implements AvailabilityService, BookingService {

  private static final int STEP_MINUTES = 30;
  private static final Duration STEP = Duration.ofMinutes(STEP_MINUTES);

  private final CatalogRepository catalog;
  private final WorkIntervalRepository schedule;
  private final AppointmentRepository appointments;
  private final Clock clock;
  private final ZoneId timezone;
  private final BookingTransaction transaction;

  public BookingApplicationService(
      CatalogRepository catalog,
      WorkIntervalRepository schedule,
      AppointmentRepository appointments,
      Clock clock,
      ZoneId timezone) {
    this(catalog, schedule, appointments, clock, timezone, BookingTransaction.direct());
  }

  public BookingApplicationService(
      CatalogRepository catalog,
      WorkIntervalRepository schedule,
      AppointmentRepository appointments,
      Clock clock,
      ZoneId timezone,
      BookingTransaction transaction) {
    this.catalog = Objects.requireNonNull(catalog);
    this.schedule = Objects.requireNonNull(schedule);
    this.appointments = Objects.requireNonNull(appointments);
    this.clock = Objects.requireNonNull(clock);
    this.timezone = Objects.requireNonNull(timezone);
    this.transaction = Objects.requireNonNull(transaction);
  }

  @Override
  public List<ServiceView> listServices() {
    return catalog.findAllServices().stream()
        .filter(ServiceOffering::active)
        .sorted(Comparator.comparingLong(ServiceOffering::id))
        .map(service -> new ServiceView(service.id(), service.name(), service.durationMinutes()))
        .toList();
  }

  @Override
  public List<SpecialistView> listSpecialists(long serviceId) {
    activeService(serviceId);
    return catalog.findAllSpecialists().stream()
        .filter(Specialist::active)
        .filter(specialist -> activePair(specialist.id(), serviceId))
        .sorted(Comparator.comparingLong(Specialist::id))
        .map(specialist -> new SpecialistView(specialist.id(), specialist.displayName()))
        .toList();
  }

  @Override
  public AvailableSlots availableSlots(long specialistId, long serviceId, LocalDate date) {
    if (date == null || date.getYear() < 1 || date.getYear() > 9999) {
      throw new InvalidSlotException("Некорректная дата поиска.");
    }
    Duration duration = compatibleService(specialistId, serviceId).duration();
    Instant now = clock.instant();
    Instant dayStart = date.atStartOfDay(timezone).toInstant();
    Instant dayEnd = date.plusDays(1).atStartOfDay(timezone).toInstant();
    TreeSet<Instant> starts = new TreeSet<>();
    List<Appointment> busy = appointments.findConfirmedBySpecialistIdAndPeriod(
        specialistId, dayStart, dayEnd.plus(duration));
    for (WorkInterval work : schedule.findWorkIntervals(specialistId, dayStart, dayEnd)) {
      Instant start = work.interval().startAt();
      Instant end = work.interval().endAt();
      if (!end.isAfter(dayStart) || !start.isBefore(dayEnd)) {
        continue;
      }
      if (start.isBefore(dayStart)) {
        // Сохраняем исходную сетку рабочего отрезка при переходе через полночь.
        start = start.plus(STEP.multipliedBy(Duration.between(start, dayStart).dividedBy(STEP)));
        if (start.isBefore(dayStart)) {
          start = start.plus(STEP);
        }
      }
      while (start.isBefore(dayEnd) && start.isBefore(end)) {
        if (start.isAfter(now)) {
          TimeInterval candidate = TimeInterval.startingAt(start, duration);
          if (work.allows(candidate, STEP_MINUTES)
              && busy.stream()
                  .noneMatch(appointment -> appointment.interval().overlaps(candidate))) {
            starts.add(start);
          }
        }
        start = start.plus(STEP);
      }
    }
    return new AvailableSlots(timezone, starts.stream()
        .map(start -> new SlotView(localTime(start), localTime(start.plus(duration))))
        .toList());
  }

  @Override
  public CreationResult createAppointment(
      long clientId, long specialistId, long serviceId, Instant startAt, String requestKey) {
    try {
      return transaction.execute(() -> confirm(clientId, specialistId, serviceId, startAt, requestKey));
    } catch (IdempotencyConflictException | SlotTakenException conflict) {
      // Повторный запрос мог получить любое из двух ограничений. Читаем после отката.
      return transaction.execute(() -> appointments.findByClientAndRequestKey(clientId, requestKey)
          .map(previous -> replay(previous, specialistId, serviceId, startAt))
          .orElseThrow(() -> conflict));
    }
  }

  private CreationResult confirm(
      long clientId, long specialistId, long serviceId, Instant startAt, String requestKey) {
    requireClient(clientId);
    if (specialistId <= 0 || serviceId <= 0 || startAt == null
        || requestKey == null || !requestKey.matches("[!-~]{1,128}")) {
      throw new InvalidSlotException("Некорректные данные подтверждения.");
    }
    Optional<Appointment> previous = appointments.findByClientAndRequestKey(clientId, requestKey);
    if (previous.isPresent()) {
      return replay(previous.get(), specialistId, serviceId, startAt);
    }
    catalog.lockSpecialistForBooking(specialistId);
    // После ожидания блокировки другой запрос мог уже успешно сохранить этот ключ.
    previous = appointments.findByClientAndRequestKey(clientId, requestKey);
    if (previous.isPresent()) {
      return replay(previous.get(), specialistId, serviceId, startAt);
    }
    Duration duration = compatibleService(specialistId, serviceId).duration();
    Instant now = clock.instant();
    if (!startAt.isAfter(now)) {
      throw new InvalidSlotException("Начало приёма должно быть позже текущего времени.");
    }
    TimeInterval interval;
    try {
      interval = TimeInterval.startingAt(startAt, duration);
    } catch (DateTimeException | ArithmeticException exception) {
      throw new InvalidSlotException("Недопустимые границы приёма.");
    }
    if (schedule.findWorkIntervals(specialistId, interval.startAt(), interval.endAt()).stream()
        .noneMatch(work -> work.allows(interval, STEP_MINUTES))) {
      throw new InvalidSlotException("Приём не помещается в рабочий отрезок или нарушает шаг.");
    }

    Appointment created = appointments.addConfirmed(
        clientId, specialistId, serviceId, interval, now, requestKey);
    return new CreationResult(view(created), false);
  }

  @Override
  public List<AppointmentView> listAppointments(long clientId, Scope scope) {
    requireClient(clientId);
    if (scope == null) {
      throw new InvalidSlotException("Некорректная область просмотра записей.");
    }
    Instant now = clock.instant();
    return appointments.findByClientId(clientId).stream()
        .filter(appointment -> appointment.isFutureConfirmed(now) == (scope == Scope.FUTURE))
        .sorted(Comparator.comparing((Appointment appointment) -> appointment.interval().startAt())
            .thenComparingLong(Appointment::id))
        .map(this::view)
        .toList();
  }

  @Override
  public AppointmentView cancelAppointment(long clientId, long appointmentId) {
    return transaction.execute(() -> cancel(clientId, appointmentId));
  }

  private AppointmentView cancel(long clientId, long appointmentId) {
    if (clientId <= 0 || appointmentId <= 0) {
      throw new InvalidSlotException("Некорректный идентификатор записи или клиента.");
    }
    Appointment appointment = appointments.findByIdAndClientId(appointmentId, clientId)
        .orElseThrow(AppointmentNotFoundException::new);
    Appointment cancellation = appointment.cancel(clock.instant());
    if (cancellation.equals(appointment)) {
      return view(appointment);
    }
    return view(appointments.saveCancellation(cancellation));
  }

  private ServiceOffering activeService(long serviceId) {
    return catalog.findService(serviceId)
        .filter(ServiceOffering::active)
        .orElseThrow(() -> new InvalidSlotException("Услуга недоступна."));
  }

  private boolean activePair(long specialistId, long serviceId) {
    return catalog.findPair(specialistId, serviceId).filter(SpecialistService::active).isPresent();
  }

  private ServiceOffering compatibleService(long specialistId, long serviceId) {
    ServiceOffering service = activeService(serviceId);
    if (catalog.findSpecialist(specialistId).filter(Specialist::active).isEmpty()
        || !activePair(specialistId, serviceId)) {
      throw new InvalidSlotException("Специалист недоступен для выбранной услуги.");
    }
    return service;
  }

  private void requireClient(long clientId) {
    if (catalog.findClient(clientId).isEmpty()) {
      throw new InvalidSlotException("Клиент не установлен.");
    }
  }

  private CreationResult replay(
      Appointment previous, long specialistId, long serviceId, Instant startAt) {
    if (!previous.matchesRequest(specialistId, serviceId, startAt)) {
      throw new IdempotencyConflictException();
    }
    return new CreationResult(view(previous), true);
  }

  private AppointmentView view(Appointment appointment) {
    Specialist specialist = catalog.findSpecialist(appointment.specialistId()).orElseThrow();
    ServiceOffering service = catalog.findService(appointment.serviceId()).orElseThrow();
    return new AppointmentView(
        appointment.id(), specialist.id(), specialist.displayName(), service.id(), service.name(),
        localTime(appointment.interval().startAt()), localTime(appointment.interval().endAt()),
        appointment.status(), localTime(appointment.createdAt()),
        appointment.cancelledAt() == null ? null : localTime(appointment.cancelledAt()));
  }

  private OffsetDateTime localTime(Instant moment) {
    return moment.atZone(timezone).toOffsetDateTime();
  }
}
