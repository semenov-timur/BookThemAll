package ru.bookthemall.backend.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import ru.bookthemall.backend.application.AvailabilityService.AvailableSlots;
import ru.bookthemall.backend.application.AvailabilityService.SlotView;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Общие входы и ожидаемые результаты для процедурной и объектной реализаций. */
class SharedScenarioTests {

  private static final JsonMapper JSON = new JsonMapper();

  static Stream<Arguments> javaCases() throws IOException {
    List<JsonNode> cases = readFixture("cases.json").valueStream()
        .filter(scenario -> scenario.required("checks").valueStream()
            .anyMatch(layer -> layer.asString().equals("java")))
        .toList();
    assertFalse(cases.isEmpty(), "В наборе отсутствуют случаи Java.");
    return cases.stream().map(scenario -> Arguments.of(text(scenario, "id"), scenario));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("javaCases")
  void commonCase(String caseId, JsonNode scenario) throws IOException {
    if (scenario.has("optional_feature")) {
      assertEquals("reschedule", text(scenario, "optional_feature"), "Неизвестная опция.");
    }
    assumeFalse(scenario.has("optional_feature"), "Перенос R9 не включён.");

    ObjectNode state = (ObjectNode) readFixture("base.json");
    state.setAll((ObjectNode) scenario.required("setup"));
    Fixture fixture = new Fixture(state);
    Instant now = instant(state, "now");
    JsonNode steps = scenario.required("steps");
    JsonNode expectations = scenario.required("expected").required("steps");
    assertEquals(steps.size(), expectations.size(), caseId);

    for (int index = 0; index < steps.size(); index++) {
      JsonNode step = steps.required(index);
      JsonNode expected = expectations.required(index);
      if (step.has("now")) {
        now = instant(step, "now");
      }
      String label = caseId + ", шаг " + (index + 1) + ": " + text(step, "operation");
      ArrayNode before = fixture.snapshot();
      ObjectNode expectedResult = (ObjectNode) expected.required("result").deepCopy();
      expectedResult.remove("http_status");

      StepResult actual = fixture.execute(step, expectedResult, now, label);
      assertEquals(expectedResult, actual.result(), label + ", ответ");

      JsonNode expectedRows = expected.required("appointments");
      ArrayNode expectedState;
      if (expectedRows.isString()) {
        assertEquals("unchanged", expectedRows.asString(), label);
        expectedState = before;
      } else {
        assertTrue(expectedRows.isArray(), label);
        expectedState = sortedRows(expectedRows);
      }
      ArrayNode after = fixture.snapshot();
      assertEquals(expectedState, after, label + ", состояние записей");
      fixture.checkViews(step, actual.views(), expectedState, label);
      fixture.checkConfirmedBySpecialist(expectedState, label);

      ObjectNode trace = JSON.createObjectNode();
      trace.put("case", caseId);
      trace.put("step", index + 1);
      trace.set("result", actual.result());
      if (actual.result().has("appointment_id")) {
        trace.put("numeric_appointment_id", actual.views().get(0).id());
      }
      trace.set("appointments", after);
      System.out.println("SCENARIO " + trace);
    }
  }

  private record StepResult(ObjectNode result, List<AppointmentView> views) {}

  static final class Fixture {

    private final ObjectNode numericIds;
    private final ZoneId timezone;
    private final List<Client> clients;
    private final List<Specialist> specialists;
    private final List<ServiceOffering> services;
    private final InMemoryBookingRepository repository;

    Fixture(ObjectNode state) {
      numericIds = (ObjectNode) state.required("numeric_ids").deepCopy();
      timezone = ZoneId.of(text(state, "timezone"));
      assertEquals(30, state.required("slot_step_minutes").asInt(), "Шаг R2");
      clients = state.required("users").valueStream()
          .map(row -> new Client(id("users", row, "id"), row.required("telegram_id").asLong()))
          .toList();
      specialists = state.required("specialists").valueStream()
          .map(row -> new Specialist(id("specialists", row, "id"), text(row, "display_name"),
              row.required("active").asBoolean()))
          .toList();
      services = state.required("services").valueStream()
          .map(row -> new ServiceOffering(id("services", row, "id"), text(row, "name"),
              row.required("duration_minutes").asInt(), row.required("active").asBoolean()))
          .toList();
      List<SpecialistService> pairs = state.required("specialist_services").valueStream()
          .map(row -> new SpecialistService(id("specialists", row, "specialist_id"),
              id("services", row, "service_id"), row.required("active").asBoolean()))
          .toList();
      List<WorkInterval> work = state.required("work_intervals").valueStream()
          .map(row -> new WorkInterval(id("work_intervals", row, "id"),
              id("specialists", row, "specialist_id"), interval(row)))
          .toList();
      List<Appointment> initial = state.required("appointments").valueStream()
          .map(row -> new Appointment(id("appointments", row, "id"),
              id("users", row, "client_id"), id("specialists", row, "specialist_id"),
              id("services", row, "service_id"), interval(row),
              AppointmentStatus.valueOf(text(row, "status")), instant(row, "created_at"),
              row.required("cancelled_at").isNull() ? null : instant(row, "cancelled_at"),
              text(row, "request_key")))
          .toList();
      repository = new InMemoryBookingRepository(
          clients, specialists, services, pairs, work, initial);
      assertEquals(sortedRows(state.required("appointments")), snapshot(), "Исходное состояние");
    }

    StepResult execute(JsonNode step, JsonNode expected, Instant now, String label) {
      BookingApplicationService service = new BookingApplicationService(
          repository, repository, repository, Clock.fixed(now, timezone), timezone);
      AvailabilityService availability = service;
      BookingService booking = service;
      ObjectNode result = JSON.createObjectNode();
      List<AppointmentView> views = new ArrayList<>();
      try {
        switch (text(step, "operation")) {
          case "available_slots" -> {
            long serviceId = id("services", step, "service_id");
            AvailableSlots slots = availability.availableSlots(
                id("specialists", step, "specialist_id"), serviceId,
                LocalDate.parse(text(step, "date")));
            result.put("code", "OK");
            result.put("timezone", slots.timezone().getId());
            ArrayNode starts = result.putArray("starts_at");
            int duration = services.stream().filter(row -> row.id() == serviceId)
                .findFirst().orElseThrow().durationMinutes();
            for (SlotView slot : slots.slots()) {
              starts.add(format(slot.startAt()));
              OffsetDateTime end = slot.startAt().toInstant().plus(Duration.ofMinutes(duration))
                  .atZone(timezone).toOffsetDateTime();
              assertEquals(end, slot.endAt(),
                  label + ", конец свободного интервала");
            }
          }
          case "create_appointment" -> {
            CreationResult created = booking.createAppointment(id("users", step, "client_id"),
                id("specialists", step, "specialist_id"), id("services", step, "service_id"),
                instant(step, "starts_at"), text(step, "request_key"));
            result.put("code", created.replayed() ? "REPLAYED" : "CREATED");
            if (created.replayed()) {
              assertEquals("REPLAYED", text(expected, "code"), label);
              assertEquals(id("appointments", expected, "appointment_id"),
                  created.appointment().id(), label + ", фактический ID повтора");
            } else {
              assertEquals("CREATED", text(expected, "code"), label);
              bindNewAppointment(text(expected, "appointment_id"), created.appointment().id(),
                  label);
            }
            views.add(created.appointment());
            appointmentResult(result, created.appointment());
          }
          case "list_appointments" -> {
            views.addAll(booking.listAppointments(id("users", step, "client_id"),
                Scope.valueOf(text(step, "scope").toUpperCase(Locale.ROOT))));
            result.put("code", "OK");
            ArrayNode ids = result.putArray("appointment_ids");
            views.forEach(view -> ids.add(alias("appointments", view.id())));
          }
          case "cancel_appointment" -> {
            AppointmentView cancelled = booking.cancelAppointment(id("users", step, "client_id"),
                id("appointments", step, "appointment_id"));
            result.put("code", "OK");
            views.add(cancelled);
            appointmentResult(result, cancelled);
          }
          default -> throw new AssertionError("Неизвестная операция Java: " + step);
        }
      } catch (BookingException exception) {
        result.put("code", exception.code());
      }
      return new StepResult(result, List.copyOf(views));
    }

    private void appointmentResult(ObjectNode result, AppointmentView appointment) {
      result.put("appointment_id", alias("appointments", appointment.id()));
      result.put("status", appointment.status().name());
    }

    long id(String group, JsonNode row, String field) {
      return numericIds.required(group).required(text(row, field)).asLong();
    }

    String alias(String group, long id) {
      return numericIds.required(group).propertyStream()
          .filter(entry -> entry.getValue().asLong() == id)
          .map(Map.Entry::getKey)
          .findFirst()
          .orElseThrow(() -> new AssertionError("Неизвестный ID " + group + ": " + id));
    }

    void bindNewAppointment(String logicalId, long actualId, String label) {
      ObjectNode ids = (ObjectNode) numericIds.required("appointments");
      assertFalse(ids.has(logicalId), label + ", повторное назначение логического ID");
      assertTrue(actualId > 0, label + ", ID новой записи");
      assertFalse(ids.valueStream().anyMatch(value -> value.asLong() == actualId),
          label + ", повторное использование числового ID");
      ids.put(logicalId, actualId);
    }

    private ObjectNode normalizedRow(Appointment row) {
      ObjectNode result = JSON.createObjectNode();
      result.put("id", alias("appointments", row.id()));
      result.put("client_id", alias("users", row.clientId()));
      result.put("specialist_id", alias("specialists", row.specialistId()));
      result.put("service_id", alias("services", row.serviceId()));
      result.put("starts_at", formatMoment(row.interval().startAt()));
      result.put("ends_at", formatMoment(row.interval().endAt()));
      result.put("status", row.status().name());
      result.put("created_at", formatMoment(row.createdAt()));
      if (row.cancelledAt() == null) {
        result.putNull("cancelled_at");
      } else {
        result.put("cancelled_at", formatMoment(row.cancelledAt()));
      }
      result.put("request_key", row.requestKey());
      return result;
    }

    InMemoryBookingRepository repository() {
      return repository;
    }

    ZoneId timezone() {
      return timezone;
    }

    ArrayNode snapshot() {
      ArrayNode rows = JSON.createArrayNode();
      clients.stream()
          .flatMap(client -> repository.findByClientId(client.id()).stream())
          .map(this::normalizedRow)
          .forEach(rows::add);
      return sortedRows(rows);
    }

    void checkViews(JsonNode step, List<AppointmentView> views, ArrayNode state, String label) {
      for (AppointmentView view : views) {
        String logicalId = alias("appointments", view.id());
        JsonNode row = state.valueStream().filter(item -> text(item, "id").equals(logicalId))
            .findFirst().orElseThrow();
        assertEquals(text(step, "client_id"), text(row, "client_id"), label + ", владелец");
        long specialistId = id("specialists", row, "specialist_id");
        long serviceId = id("services", row, "service_id");
        String specialistName = specialists.stream().filter(item -> item.id() == specialistId)
            .findFirst().orElseThrow().displayName();
        String serviceName = services.stream().filter(item -> item.id() == serviceId)
            .findFirst().orElseThrow().name();
        AppointmentView expected = new AppointmentView(
            id("appointments", row, "id"), specialistId, specialistName, serviceId, serviceName,
            offset(row, "starts_at"), offset(row, "ends_at"),
            AppointmentStatus.valueOf(text(row, "status")), offset(row, "created_at"),
            row.required("cancelled_at").isNull() ? null : offset(row, "cancelled_at"));
        assertEquals(expected, view, label + ", представление записи " + logicalId);
      }
    }

    void checkConfirmedBySpecialist(ArrayNode state, String label) {
      for (Specialist specialist : specialists) {
        ArrayNode expected = JSON.createArrayNode();
        state.valueStream()
            .filter(row -> id("specialists", row, "specialist_id") == specialist.id())
            .filter(row -> text(row, "status").equals("CONFIRMED"))
            .forEach(expected::add);
        ArrayNode actual = JSON.createArrayNode();
        repository.findConfirmedBySpecialistId(specialist.id()).stream()
            .map(this::normalizedRow)
            .forEach(actual::add);
        assertEquals(sortedRows(expected), sortedRows(actual), label + ", занятые интервалы");
      }
    }

    private String formatMoment(Instant moment) {
      return format(moment.atZone(timezone).toOffsetDateTime());
    }
  }

  static JsonNode readFixture(String name) throws IOException {
    try (InputStream stream = SharedScenarioTests.class.getResourceAsStream("/scenarios/" + name)) {
      assertNotNull(stream, "Отсутствуют общие тестовые данные " + name);
      return JSON.readTree(stream);
    }
  }

  static ArrayNode sortedRows(JsonNode rows) {
    ArrayNode sorted = JSON.createArrayNode();
    rows.valueStream().sorted(Comparator.comparing(row -> text(row, "id"))).forEach(sorted::add);
    return sorted;
  }

  static String text(JsonNode row, String name) {
    return row.required(name).asString();
  }

  private static OffsetDateTime offset(JsonNode row, String name) {
    return OffsetDateTime.parse(text(row, name));
  }

  static Instant instant(JsonNode row, String name) {
    return offset(row, name).toInstant();
  }

  private static TimeInterval interval(JsonNode row) {
    return new TimeInterval(instant(row, "starts_at"), instant(row, "ends_at"));
  }

  private static String format(OffsetDateTime moment) {
    return moment.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
  }
}
