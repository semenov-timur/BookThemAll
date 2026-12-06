package ru.bookthemall.backend.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ru.bookthemall.backend.application.AvailabilityService.AvailableSlots;
import ru.bookthemall.backend.application.AvailabilityService.ServiceView;
import ru.bookthemall.backend.application.AvailabilityService.SlotView;
import ru.bookthemall.backend.application.AvailabilityService.SpecialistView;
import ru.bookthemall.backend.application.BookingService.AppointmentView;
import ru.bookthemall.backend.application.BookingService.CreationResult;
import ru.bookthemall.backend.application.BookingService.Scope;
import ru.bookthemall.backend.domain.Appointment;
import ru.bookthemall.backend.domain.AppointmentStatus;
import ru.bookthemall.backend.domain.Client;
import ru.bookthemall.backend.domain.ServiceOffering;
import ru.bookthemall.backend.domain.Specialist;
import ru.bookthemall.backend.domain.SpecialistService;
import ru.bookthemall.backend.domain.TimeInterval;
import ru.bookthemall.backend.domain.WorkInterval;
import ru.bookthemall.backend.errors.BookingException;
import ru.bookthemall.backend.persistence.InMemoryBookingRepository;

class BookingApplicationServiceTests {

  private static final ZoneId MOSCOW = ZoneId.of("Europe/Moscow");
  private static final LocalDate DATE = LocalDate.parse("2030-01-15");
  private static final Instant NOW = moment("09:00");
  private static final List<Specialist> SPECIALISTS = List.of(
      new Specialist(1, "Специалист А", true), new Specialist(2, "Специалист Б", true));
  private static final List<ServiceOffering> SERVICES = List.of(
      new ServiceOffering(1, "Консультация", 30, true),
      new ServiceOffering(2, "Расширенная консультация", 60, true));
  private static final List<SpecialistService> PAIRS = List.of(
      new SpecialistService(1, 1, true), new SpecialistService(1, 2, true),
      new SpecialistService(2, 1, true), new SpecialistService(2, 2, true));
  private static final List<WorkInterval> WORK = List.of(
      new WorkInterval(1, 1, interval("10:00", "12:00")),
      new WorkInterval(2, 2, interval("10:00", "12:00")));

  private Appointment initial;
  private InMemoryBookingRepository repository;
  private BookingApplicationService service;

  @BeforeEach
  void restoreState() {
    initial = Appointment.confirmed(1, 1, 1, 1, interval("10:30", "11:00"),
        moment("08:00"), "initial-p1");
    repository = repository(SPECIALISTS, SERVICES, PAIRS, WORK, List.of(initial));
    service = at(NOW);
  }

  @Test
  void searchAndConfirmationPreserveExpectedState() {
    assertEquals(List.of(new ServiceView(1, "Консультация", 30),
        new ServiceView(2, "Расширенная консультация", 60)), service.listServices());
    assertEquals(List.of(new SpecialistView(1, "Специалист А"),
        new SpecialistView(2, "Специалист Б")), service.listSpecialists(2));
    assertEquals(new AvailableSlots(MOSCOW, List.of(slot("10:00", "10:30"),
        slot("11:00", "11:30"), slot("11:30", "12:00"))),
        service.availableSlots(1, 1, DATE));
    assertEquals(new AvailableSlots(MOSCOW, List.of(slot("11:00", "12:00"))),
        service.availableSlots(1, 2, DATE));
    assertInitialState();

    CreationResult result = service.createAppointment(2, 1, 2, moment("11:00"), "S3-create");
    Appointment expected = Appointment.confirmed(2, 2, 1, 2, interval("11:00", "12:00"),
        NOW, "S3-create");
    AppointmentView view = new AppointmentView(2, 1, "Специалист А", 2,
        "Расширенная консультация", local("11:00"), local("12:00"),
        AppointmentStatus.CONFIRMED, local("09:00"), null);
    assertEquals(new CreationResult(view, false), result);
    assertEquals(List.of(view), service.listAppointments(2, Scope.FUTURE));
    assertEquals(List.of(), service.listAppointments(2, Scope.HISTORY));
    assertEquals(List.of(initial, expected), repository.findConfirmedBySpecialistId(1));
    assertEquals(List.of(slot("10:00", "10:30")), service.availableSlots(1, 1, DATE).slots());
    assertEquals(1, service.listAppointments(1, Scope.FUTURE).get(0).id());
  }

  @Test
  void overlapRejectsWithoutMutationAndDifferentSpecialistSucceeds() {
    rejected("SLOT_TAKEN",
        () -> service.createAppointment(2, 1, 1, moment("10:30"), "S4-A"));
    rejected("SLOT_TAKEN",
        () -> service.createAppointment(2, 1, 2, moment("10:00"), "overlap"));
    assertInitialState();
    CreationResult result = service.createAppointment(2, 2, 1, moment("10:30"), "S4-B");
    assertEquals(2, result.appointment().id());
    assertEquals(List.of(initial), repository.findByClientId(1));
    assertEquals(List.of(Appointment.confirmed(2, 2, 2, 1, interval("10:30", "11:00"),
        NOW, "S4-B")), repository.findByClientId(2));
  }

  @Test
  void ownerIsolationAndRepeatedCancellationRetainFirstTimestamp() {
    BookingException foreign = rejected("NOT_FOUND", () -> service.cancelAppointment(2, 1));
    BookingException absent = rejected("NOT_FOUND", () -> service.cancelAppointment(2, 9999));
    assertEquals(absent.getMessage(), foreign.getMessage());
    assertInitialState();
    AppointmentView first = service.cancelAppointment(1, 1);
    AppointmentView repeated = at(moment("09:05")).cancelAppointment(1, 1);
    assertEquals(first, repeated);
    assertEquals(local("09:00"), first.cancelledAt());
    assertEquals(AppointmentStatus.CANCELLED, first.status());
    assertEquals(List.of(initial.cancel(NOW)), repository.findByClientId(1));
    assertEquals(List.of(first), service.listAppointments(1, Scope.HISTORY));
    assertEquals(List.of(), service.listAppointments(1, Scope.FUTURE));
    assertEquals(List.of(slot("10:00", "10:30"), slot("10:30", "11:00"),
        slot("11:00", "11:30"), slot("11:30", "12:00")),
        service.availableSlots(1, 1, DATE).slots());
  }

  @Test
  void invalidInputsAndBoundaryTimesLeaveInitialState() {
    rejected("INVALID_INPUT", () -> service.availableSlots(1, 1, null));
    rejected("INVALID_INPUT", () -> service.availableSlots(1, 9999, DATE));
    rejected("INVALID_INPUT", () -> service.listSpecialists(9999));
    rejected("INVALID_INPUT", () -> service.listAppointments(9999, Scope.FUTURE));
    rejected("INVALID_INPUT", () -> service.listAppointments(1, null));
    rejected("INVALID_INPUT", () -> service.cancelAppointment(1, 0));
    for (String key : List.of("", "two words", "key\n", "x".repeat(129), "ключ")) {
      rejected("INVALID_INPUT", () -> service.createAppointment(2, 1, 1, moment("11:00"), key));
    }
    rejected("INVALID_INPUT", () -> service.createAppointment(2, 1, 1, null, "missing"));
    rejected("INVALID_INPUT", () -> service.createAppointment(2, 1, 1, NOW, "now"));
    rejected("INVALID_INPUT",
        () -> service.createAppointment(2, 1, 1, moment("10:15"), "off-grid"));
    rejected("INVALID_INPUT",
        () -> service.createAppointment(2, 1, 2, moment("11:30"), "too-long"));
    rejected("INVALID_INPUT",
        () -> service.createAppointment(2, 1, 1, Instant.MAX, "overflow"));
    BookingApplicationService later = at(moment("10:30"));
    rejected("INVALID_INPUT", () -> later.cancelAppointment(1, 1));
    assertEquals(List.of(), later.listAppointments(1, Scope.FUTURE));
    assertEquals(1, later.listAppointments(1, Scope.HISTORY).get(0).id());
    assertEquals(List.of(slot("11:00", "11:30"), slot("11:30", "12:00")),
        later.availableSlots(1, 1, DATE).slots());
    assertEquals(List.of(), service.availableSlots(1, 1, DATE.plusDays(1)).slots());
    assertInitialState();
  }

  @Test
  void replayReturnsOriginalIdentityEvenAfterCancellationAndStart() {
    CreationResult first = service.createAppointment(2, 1, 1, moment("11:00"), "repeat");
    CreationResult repeat = at(moment("09:05")).createAppointment(
        2, 1, 1, local("11:00").withOffsetSameInstant(ZoneOffset.UTC).toInstant(), "repeat");
    assertFalse(first.replayed());
    assertEquals(new CreationResult(first.appointment(), true), repeat);
    rejected("IDEMPOTENCY_CONFLICT",
        () -> service.createAppointment(2, 2, 1, moment("11:00"), "repeat"));
    AppointmentView cancelled = at(moment("09:05")).cancelAppointment(2, first.appointment().id());
    assertEquals(new CreationResult(cancelled, true),
        at(moment("11:00")).createAppointment(2, 1, 1, moment("11:00"), "repeat"));
    assertEquals(List.of(initial), repository.findByClientId(1));
    assertEquals(List.of(Appointment.confirmed(2, 2, 1, 1, interval("11:00", "11:30"),
        NOW, "repeat").cancel(moment("09:05"))), repository.findByClientId(2));
    assertEquals(List.of(cancelled), service.listAppointments(2, Scope.HISTORY));
    CreationResult independent = service.createAppointment(3, 1, 1, moment("11:00"), "repeat");
    assertEquals(3, independent.appointment().id());
  }

  @Test
  void catalogFiltersInactiveRowsButExistingHistoryKeepsNamesAndBounds() {
    repository = repository(
        List.of(SPECIALISTS.get(0), new Specialist(2, "Специалист Б", false)),
        List.of(new ServiceOffering(1, "Консультация", 60, false), SERVICES.get(1)),
        List.of(new SpecialistService(1, 2, false), new SpecialistService(2, 2, true),
            PAIRS.get(0)), WORK, List.of(initial));
    service = at(NOW);
    assertEquals(List.of(new ServiceView(2, "Расширенная консультация", 60)),
        service.listServices());
    assertEquals(List.of(), service.listSpecialists(2));
    rejected("INVALID_INPUT", () -> service.listSpecialists(1));
    rejected("INVALID_INPUT", () -> service.availableSlots(1, 2, DATE));
    rejected("INVALID_INPUT",
        () -> service.createAppointment(2, 2, 2, moment("10:00"), "inactive"));
    AppointmentView original = service.listAppointments(1, Scope.FUTURE).get(0);
    assertEquals(local("11:00"), original.endAt());
    assertEquals("Консультация", original.serviceName());
    assertEquals(new CreationResult(original, true),
        service.createAppointment(1, 1, 1, moment("10:30"), "initial-p1"));
    assertInitialState();
  }

  @Test
  void newDurationAffectsSearchAndNewBookingOnly() {
    repository = repository(SPECIALISTS,
        List.of(new ServiceOffering(1, "Консультация", 60, true), SERVICES.get(1)),
        PAIRS, WORK, List.of(initial));
    service = at(NOW);
    assertEquals(List.of(slot("11:00", "12:00")), service.availableSlots(1, 1, DATE).slots());
    AppointmentView original = service.listAppointments(1, Scope.FUTURE).get(0);
    assertEquals(local("11:00"), original.endAt());
    assertEquals(new CreationResult(original, true),
        service.createAppointment(1, 1, 1, moment("10:30"), "initial-p1"));
    CreationResult created = service.createAppointment(2, 1, 1, moment("11:00"), "duration");
    assertEquals(local("12:00"), created.appointment().endAt());
    assertEquals(List.of(initial), repository.findByClientId(1));
    assertEquals(List.of(Appointment.confirmed(2, 2, 1, 1, interval("11:00", "12:00"),
        NOW, "duration")), repository.findByClientId(2));
  }

  @Test
  void ownListSortsByInstantAndIdIndependentlyOfInsertionOrder() {
    service.createAppointment(2, 1, 1, moment("11:00"), "first");
    service.createAppointment(2, 2, 1, moment("10:00"), "earlier");
    service.createAppointment(2, 2, 1, moment("11:00"), "same-start");
    assertEquals(List.of(3L, 2L, 4L),
        service.listAppointments(2, Scope.FUTURE).stream().map(AppointmentView::id).toList());
    assertEquals(List.of(3L), at(moment("10:00")).listAppointments(2, Scope.HISTORY)
        .stream().map(AppointmentView::id).toList());
    assertEquals(List.of(initial), repository.findByClientId(1));
    assertEquals(3, repository.findByClientId(2).size());
  }

  @Test
  void crossMidnightGridUsesOrganizationDateAndDeduplicatesOverlappingWork() {
    Instant workStart = Instant.parse("2030-01-14T20:45:00Z");
    Instant workEnd = Instant.parse("2030-01-14T23:45:00Z");
    repository = repository(SPECIALISTS, SERVICES, PAIRS, List.of(
        new WorkInterval(1, 1, new TimeInterval(workStart, workEnd)),
        new WorkInterval(2, 1, new TimeInterval(workStart.plusSeconds(1800), workEnd))), List.of());
    service = at(workStart.minusSeconds(3600));
    AvailableSlots slots = service.availableSlots(1, 1, DATE);
    assertEquals(List.of(slot("00:15", "00:45"), slot("00:45", "01:15"),
        slot("01:15", "01:45"), slot("01:45", "02:15"), slot("02:15", "02:45")), slots.slots());
    assertTrue(repository.findByClientId(2).isEmpty());
    rejected("INVALID_INPUT",
        () -> service.createAppointment(2, 1, 1, moment("00:00"), "wrong-grid"));
    assertEquals(local("00:45"), service.createAppointment(2, 1, 1, moment("00:15"),
        "cross-midnight").appointment().endAt());
  }

  @Test
  void independentParallelCommandsDoNotOverlapAndSameKeyReplays() throws Exception {
    List<String> distinct = parallel(
        () -> createOutcome(2, "parallel-a"), () -> createOutcome(3, "parallel-b"));
    assertEquals(List.of("CREATED", "SLOT_TAKEN"), distinct.stream().sorted().toList());
    assertEquals(2, repository.findConfirmedBySpecialistId(1).size());
    assertEquals(1, repository.findByClientId(2).size() + repository.findByClientId(3).size());

    restoreState();
    List<String> sameKey = parallel(
        () -> createOutcome(2, "parallel-repeat"), () -> createOutcome(2, "parallel-repeat"));
    assertEquals(List.of("CREATED", "REPLAYED"), sameKey.stream().sorted().toList());
    assertEquals(List.of(Appointment.confirmed(2, 2, 1, 1, interval("11:00", "11:30"),
        NOW, "parallel-repeat")), repository.findByClientId(2));
    assertEquals(List.of(initial, repository.findByClientId(2).get(0)),
        repository.findConfirmedBySpecialistId(1));
  }

  private String createOutcome(long clientId, String key) {
    try {
      return service.createAppointment(clientId, 1, 1, moment("11:00"), key).replayed()
          ? "REPLAYED" : "CREATED";
    } catch (BookingException exception) {
      return exception.code();
    }
  }

  private static List<String> parallel(Callable<String> first, Callable<String> second)
      throws Exception {
    var executor = Executors.newFixedThreadPool(2);
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch start = new CountDownLatch(1);
    try {
      var one = executor.submit(() -> {
        ready.countDown();
        start.await();
        return first.call();
      });
      var two = executor.submit(() -> {
        ready.countDown();
        start.await();
        return second.call();
      });
      assertTrue(ready.await(5, TimeUnit.SECONDS));
      start.countDown();
      return List.of(one.get(5, TimeUnit.SECONDS), two.get(5, TimeUnit.SECONDS));
    } finally {
      executor.shutdownNow();
    }
  }

  private void assertInitialState() {
    assertEquals(List.of(initial), repository.findByClientId(1));
    assertEquals(List.of(), repository.findByClientId(2));
    assertEquals(List.of(), repository.findByClientId(3));
  }

  private BookingApplicationService at(Instant now) {
    return new BookingApplicationService(repository, repository, repository,
        Clock.fixed(now, ZoneOffset.UTC), MOSCOW);
  }

  private static InMemoryBookingRepository repository(
      List<Specialist> specialists, List<ServiceOffering> services, List<SpecialistService> pairs,
      List<WorkInterval> work, List<Appointment> appointments) {
    return new InMemoryBookingRepository(
        List.of(new Client(1, 10001), new Client(2, 10002), new Client(3, 10003)),
        specialists, services, pairs, work, appointments);
  }

  private static BookingException rejected(String code, Runnable action) {
    BookingException exception = assertThrows(BookingException.class, action::run);
    assertEquals(code, exception.code());
    return exception;
  }

  private static OffsetDateTime local(String time) {
    return OffsetDateTime.parse(DATE + "T" + time + ":00+03:00");
  }

  private static Instant moment(String time) {
    return local(time).toInstant();
  }

  private static TimeInterval interval(String start, String end) {
    return new TimeInterval(moment(start), moment(end));
  }

  private static SlotView slot(String start, String end) {
    return new SlotView(local(start), local(end));
  }
}
