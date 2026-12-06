package ru.bookthemall.backend.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ru.bookthemall.backend.domain.Appointment;
import ru.bookthemall.backend.domain.AppointmentStatus;
import ru.bookthemall.backend.domain.Client;
import ru.bookthemall.backend.domain.ServiceOffering;
import ru.bookthemall.backend.domain.Specialist;
import ru.bookthemall.backend.domain.SpecialistService;
import ru.bookthemall.backend.domain.TimeInterval;
import ru.bookthemall.backend.domain.WorkInterval;
import ru.bookthemall.backend.errors.AppointmentNotFoundException;
import ru.bookthemall.backend.errors.IdempotencyConflictException;
import ru.bookthemall.backend.errors.SlotTakenException;
import ru.bookthemall.backend.ports.AppointmentRepository;
import ru.bookthemall.backend.ports.CatalogRepository;
import ru.bookthemall.backend.ports.WorkIntervalRepository;

class InMemoryBookingRepositoryTests {

  private static final Instant NOW = Instant.parse("2030-01-15T06:00:00Z");
  private static final Instant START = Instant.parse("2030-01-15T07:00:00Z");
  private static final TimeInterval HOUR = TimeInterval.startingAt(
      START.plusSeconds(3600), Duration.ofHours(1));

  private CatalogRepository catalog;
  private WorkIntervalRepository schedule;
  private AppointmentRepository appointments;
  private Appointment initial;

  @BeforeEach
  void restoreState() {
    initial = Appointment.confirmed(
        1, 1, 1, 1, TimeInterval.startingAt(START.plusSeconds(1800), Duration.ofMinutes(30)),
        NOW.minusSeconds(3600), "initial-p1");
    InMemoryBookingRepository repository = new InMemoryBookingRepository(
        List.of(new Client(1, 10001), new Client(2, 10002), new Client(3, 10003)),
        List.of(new Specialist(1, "Специалист А", true), new Specialist(2, "Специалист Б", true)),
        List.of(
            new ServiceOffering(1, "Консультация", 30, true),
            new ServiceOffering(2, "Расширенная консультация", 60, true)),
        List.of(
            new SpecialistService(1, 1, true), new SpecialistService(1, 2, true),
            new SpecialistService(2, 1, true), new SpecialistService(2, 2, true)),
        List.of(
            new WorkInterval(1, 1, TimeInterval.startingAt(START, Duration.ofHours(2))),
            new WorkInterval(2, 2, TimeInterval.startingAt(START, Duration.ofHours(2)))),
        List.of(initial));
    catalog = repository;
    schedule = repository;
    appointments = repository;
  }

  @Test
  void threePortsExposeCatalogScheduleAndOwnedHistory() {
    assertEquals(2L, catalog.findClientByTelegramId(10002).orElseThrow().id());
    assertEquals(Duration.ofHours(1), catalog.findService(2).orElseThrow().duration());
    assertTrue(catalog.findPair(1, 2).orElseThrow().active());
    assertTrue(catalog.findService(9999).isEmpty());
    assertEquals(1, schedule.findWorkIntervals(1).size());
    assertEquals(List.of(initial), appointments.findByClientId(1));
    assertTrue(appointments.findByIdAndClientId(1, 2).isEmpty());
    assertThrows(UnsupportedOperationException.class,
        () -> appointments.findByClientId(1).clear());
    assertEquals(List.of(initial), appointments.findByClientId(1));
  }

  @Test
  void insertionRejectsOverlapAndDuplicateKeyWithoutChangingState() {
    assertEquals("SLOT_TAKEN", assertThrows(SlotTakenException.class,
        () -> appointments.addConfirmed(
            2, 1, 2, TimeInterval.startingAt(START, Duration.ofHours(1)), NOW, "busy")).code());
    assertEquals(List.of(initial), appointments.findConfirmedBySpecialistId(1));
    Appointment created = appointments.addConfirmed(2, 1, 2, HOUR, NOW, "new");
    assertEquals(Appointment.confirmed(2, 2, 1, 2, HOUR, NOW, "new"), created);
    assertEquals(created, appointments.findByClientAndRequestKey(2, "new").orElseThrow());
    assertTrue(appointments.findByClientAndRequestKey(3, "new").isEmpty());
    assertEquals("IDEMPOTENCY_CONFLICT", assertThrows(IdempotencyConflictException.class,
        () -> appointments.addConfirmed(2, 1, 2, HOUR, NOW, "new")).code());
    assertEquals("SLOT_TAKEN", assertThrows(SlotTakenException.class,
        () -> appointments.addConfirmed(3, 1, 2, HOUR, NOW, "other")).code());
    assertEquals(List.of(initial, created), appointments.findConfirmedBySpecialistId(1));
    assertEquals(List.of(created), appointments.findByClientId(2));
    assertTrue(appointments.findByClientId(3).isEmpty());
    Appointment independent = appointments.addConfirmed(3, 2, 2, HOUR, NOW, "other");
    assertEquals(Appointment.confirmed(3, 3, 2, 2, HOUR, NOW, "other"), independent);
    assertEquals(List.of(independent), appointments.findConfirmedBySpecialistId(2));
    assertEquals(List.of(initial, created), appointments.findConfirmedBySpecialistId(1));
  }

  @Test
  void cancellationPreservesIdentityAndAllowsNewBooking() {
    Appointment created = appointments.addConfirmed(2, 1, 2, HOUR, NOW, "new");
    Appointment first = appointments.saveCancellation(created.cancel(NOW));
    Appointment repeat = appointments.saveCancellation(created.cancel(NOW.plusSeconds(60)));
    assertEquals(first, repeat);
    assertEquals(created.cancel(NOW), repeat);
    assertEquals(AppointmentStatus.CANCELLED, repeat.status());
    assertEquals(NOW, repeat.cancelledAt());
    assertEquals(List.of(initial), appointments.findConfirmedBySpecialistId(1));
    assertEquals(first, appointments.findByClientAndRequestKey(2, "new").orElseThrow());
    assertFalse(appointments.findByIdAndClientId(first.id(), 3).isPresent());

    Appointment forged = new Appointment(
        first.id(), 3, first.specialistId(), first.serviceId(), first.interval(),
        first.status(), first.createdAt(), first.cancelledAt(), first.requestKey());
    assertEquals("NOT_FOUND", assertThrows(AppointmentNotFoundException.class,
        () -> appointments.saveCancellation(forged)).code());
    assertEquals(List.of(first), appointments.findByClientId(2));
    Appointment replacement = appointments.addConfirmed(3, 1, 2, HOUR, NOW, "new");
    assertEquals(3, replacement.id());
    assertEquals(List.of(initial, replacement), appointments.findConfirmedBySpecialistId(1));
    assertEquals(List.of(first), appointments.findByClientId(2));
  }
}
