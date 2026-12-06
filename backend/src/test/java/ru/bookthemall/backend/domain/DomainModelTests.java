package ru.bookthemall.backend.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import ru.bookthemall.backend.errors.BookingException;
import ru.bookthemall.backend.errors.InvalidSlotException;

class DomainModelTests {

  private static final Instant NOW = Instant.parse("2030-01-15T06:00:00Z");
  private static final Instant START = Instant.parse("2030-01-15T07:30:00Z");

  @ParameterizedTest
  @CsvSource({
      "-30, 30, false",
      "-30, 60, true",
      "0, 30, true",
      "30, 30, false"
  })
  void halfOpenIntervalsRespectAdjacentBoundaries(
      int offsetMinutes, int durationMinutes, boolean expected) {
    TimeInterval existing = TimeInterval.startingAt(START, Duration.ofMinutes(30));
    TimeInterval requested = TimeInterval.startingAt(
        START.plus(Duration.ofMinutes(offsetMinutes)), Duration.ofMinutes(durationMinutes));
    assertEquals(expected, existing.overlaps(requested));
    assertEquals(expected, requested.overlaps(existing));
  }

  @Test
  void zeroAndNegativeDurationsAreRejected() {
    assertThrows(IllegalArgumentException.class, () -> new TimeInterval(START, START));
    assertThrows(IllegalArgumentException.class,
        () -> TimeInterval.startingAt(START, Duration.ofMinutes(-1)));
    assertThrows(IllegalArgumentException.class,
        () -> new ServiceOffering(1, "Услуга", 0, true));
  }

  @Test
  void workIntervalUsesItsOwnGridAndWholeDuration() {
    Instant start = Instant.parse("2030-01-15T07:15:00Z");
    WorkInterval work = new WorkInterval(
        1, 1, TimeInterval.startingAt(start, Duration.ofMinutes(105)));
    assertTrue(work.allows(TimeInterval.startingAt(start, Duration.ofMinutes(30)), 30));
    assertFalse(work.allows(
        TimeInterval.startingAt(start.plusSeconds(900), Duration.ofMinutes(30)), 30));
    assertFalse(work.allows(
        TimeInterval.startingAt(start.minusSeconds(1800), Duration.ofMinutes(30)), 30));
    assertFalse(work.allows(
        TimeInterval.startingAt(start.plusSeconds(5400), Duration.ofMinutes(30)), 30));
    WorkInterval regular = new WorkInterval(
        2, 1, TimeInterval.startingAt(start, Duration.ofHours(2)));
    assertTrue(regular.allows(
        TimeInterval.startingAt(start.plusSeconds(5400), Duration.ofMinutes(30)), 30));
    assertThrows(IllegalArgumentException.class,
        () -> regular.allows(regular.interval(), 0));
  }

  @Test
  void cancellationKeepsOriginalDataAndFirstMoment() {
    Appointment initial = initialAppointment();
    Appointment cancelled = initial.cancel(NOW);
    assertEquals(AppointmentStatus.CONFIRMED, initial.status());
    assertEquals(new Appointment(
        initial.id(), initial.clientId(), initial.specialistId(), initial.serviceId(),
        initial.interval(), AppointmentStatus.CANCELLED, initial.createdAt(), NOW,
        initial.requestKey()), cancelled);
    assertSame(cancelled, cancelled.cancel(START.plusSeconds(3600)));
    assertTrue(cancelled.matchesRequest(1, 1, START));
    assertFalse(cancelled.matchesRequest(1, 2, START));
    assertFalse(cancelled.matchesRequest(1, 1, START.plusSeconds(1800)));
    assertFalse(cancelled.conflictsWith(initial));
  }

  @Test
  void appointmentCannotBeCancelledAtOrAfterStart() {
    Appointment initial = initialAppointment();
    assertTrue(initial.isFutureConfirmed(NOW));
    assertFalse(initial.isFutureConfirmed(START));
    BookingException refusal = assertThrows(InvalidSlotException.class,
        () -> initial.cancel(START));
    assertEquals("INVALID_INPUT", refusal.code());
    assertThrows(InvalidSlotException.class, () -> initial.cancel(START.plusSeconds(1)));
    assertEquals(initialAppointment(), initial);
  }

  @Test
  void statusAndCancellationTimeMustAgree() {
    Appointment initial = initialAppointment();
    assertThrows(IllegalArgumentException.class,
        () -> new Appointment(
            1, 1, 1, 1, initial.interval(), AppointmentStatus.CANCELLED,
            initial.createdAt(), null, "initial"));
    assertThrows(IllegalArgumentException.class,
        () -> new Appointment(
            1, 1, 1, 1, initial.interval(), AppointmentStatus.CONFIRMED,
            initial.createdAt(), NOW, "initial"));
  }

  private static Appointment initialAppointment() {
    return Appointment.confirmed(
        1, 1, 1, 1, TimeInterval.startingAt(START, Duration.ofMinutes(30)),
        NOW.minusSeconds(3600), "initial");
  }
}
