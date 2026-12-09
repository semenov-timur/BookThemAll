package ru.bookthemall.backend.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.bookthemall.backend.application.BookingService;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = "bookthemall.service-token=synthetic-postgres-test")
@ActiveProfiles("postgres")
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "BOOKTHEMALL_TEST_DB_URL", matches = ".+")
class PostgresApiTests {

  @DynamicPropertySource
  static void database(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url", () -> System.getenv("BOOKTHEMALL_TEST_DB_URL"));
  }

  private static final Instant BASE_NOW = Instant.parse("2030-01-15T06:00:00Z");

  static final class ScenarioClock extends Clock {
    private final AtomicReference<Instant> now = new AtomicReference<>(BASE_NOW);

    void set(Instant instant) {
      now.set(instant);
    }

    @Override
    public Instant instant() {
      return now.get();
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return Clock.fixed(instant(), zone);
    }
  }

  @TestConfiguration
  static class FixedClock {
    @Bean
    @Primary
    ScenarioClock scenarioClock() {
      return new ScenarioClock();
    }
  }

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate jdbc;
  @Autowired JsonMapper json;
  @Autowired PlatformTransactionManager manager;
  @Autowired ScenarioClock clock;
  @Autowired BookingService booking;
  private boolean seeded;

  @BeforeEach
  void seed() {
    clock.set(BASE_NOW);
    new TransactionTemplate(manager).executeWithoutResult(transaction -> {
      assertEquals(0, count("SELECT count(*) FROM users WHERE id BETWEEN 82001 AND 82003 OR telegram_id BETWEEN 92001 AND 92004"));
      jdbc.update("INSERT INTO users (id,telegram_id) VALUES (82001,92001),(82002,92002),(82003,92003)");
      jdbc.update("INSERT INTO specialists (id,display_name) VALUES (82001,'Тест А'),(82002,'Тест Б')");
      jdbc.update("INSERT INTO services (id,name,duration_minutes) VALUES (82001,'Консультация',30),(82002,'Расширенная консультация',60)");
      jdbc.update("INSERT INTO specialist_services (specialist_id,service_id) VALUES (82001,82001),(82001,82002),(82002,82001),(82002,82002)");
      jdbc.update("""
          INSERT INTO work_intervals (id,specialist_id,starts_at,ends_at) VALUES
          (82001,82001,'2030-01-15 10:00+03','2030-01-15 12:00+03'),
          (82002,82002,'2030-01-15 10:00+03','2030-01-15 12:00+03'),
          (82003,82001,'2030-01-16 10:00+03','2030-01-16 12:00+03')
          """);
      jdbc.update("""
          INSERT INTO appointments (id,client_id,specialist_id,service_id,starts_at,ends_at,
                                    status,created_at,request_key)
          VALUES (82001,82001,82001,82001,'2030-01-15 10:30+03','2030-01-15 11:00+03',
                  'CONFIRMED','2030-01-15 08:00+03','initial-p1')
          """);
    });
    seeded = true;
  }

  @AfterEach
  void cleanup() {
    if (!seeded) {
      return;
    }
    new TransactionTemplate(manager).executeWithoutResult(transaction -> {
      jdbc.update("DELETE FROM appointments WHERE client_id IN (82001,82002,82003)");
      jdbc.update("DELETE FROM work_intervals WHERE id IN (82001,82002,82003)");
      jdbc.update("DELETE FROM specialist_services WHERE specialist_id IN (82001,82002)");
      jdbc.update("DELETE FROM services WHERE id IN (82001,82002)");
      jdbc.update("DELETE FROM specialists WHERE id IN (82001,82002)");
      jdbc.update("DELETE FROM users WHERE telegram_id IN (92001,92002,92003,92004)");
    });
  }

  @Test
  void s2s3ViewCancelAndSearchAgain() throws Exception {
    mvc.perform(slots(92002, 82001, 82002, "2030-01-15"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.slots.length()").value(1))
        .andExpect(jsonPath("$.slots[0].startAt").value("2030-01-15T11:00:00+03:00"));
    MvcResult created = mvc.perform(confirm(92002, 82001, 82002, "11:00", "life"))
        .andExpect(status().isCreated()).andReturn();
    long id = id(created);
    mvc.perform(confirm(92002, 82001, 82002, "11:00", "life"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));
    mvc.perform(confirm(92002, 82001, 82001, "11:00", "life"))
        .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
    mvc.perform(confirm(92003, 82001, 82001, "11:00", "busy"))
        .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SLOT_TAKEN"));
    mvc.perform(auth(get("/api/v1/appointments/me"), 92002))
        .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].id").value(id));
    mvc.perform(auth(get("/api/v1/appointments/me"), 92003))
        .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    mvc.perform(auth(post("/api/v1/appointments/{id}/cancel", id), 92003))
        .andExpect(status().isNotFound());
    assertEquals(2, fixtureAppointments());
    MvcResult cancelled = mvc.perform(auth(post("/api/v1/appointments/{id}/cancel", id), 92002))
        .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED")).andReturn();
    MvcResult repeated = mvc.perform(auth(post("/api/v1/appointments/{id}/cancel", id), 92002))
        .andExpect(status().isOk()).andReturn();
    assertEquals(json.readTree(cancelled.getResponse().getContentAsString()),
        json.readTree(repeated.getResponse().getContentAsString()));
    mvc.perform(confirm(92002, 82001, 82002, "11:00", "life"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id))
        .andExpect(jsonPath("$.status").value("CANCELLED"));
    mvc.perform(auth(get("/api/v1/appointments/me").param("scope", "history"), 92002))
        .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].id").value(id));
    mvc.perform(slots(92002, 82001, 82002, "2030-01-15"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.slots[0].startAt").value("2030-01-15T11:00:00+03:00"));
    mvc.perform(slots(92002, 82001, 82002, "2030-01-16"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.slots.length()").value(3));
    assertEquals(2, fixtureAppointments());
    assertEquals(1, count("SELECT count(*) FROM appointments WHERE specialist_id=82001 AND status='CONFIRMED'"));
    assertEquals(1, count("SELECT count(*) FROM appointments WHERE id=82001 AND status='CONFIRMED'"));
    System.out.println("POSTGRES lifecycle S2→S3→view→cancel→search: 201,200,409,409,404,200; P1 confirmed, P2 cancelled; rows=2");
  }

  @Test
  void s7IndependentTransactionsLeaveOneBooking() throws Exception {
    // Оба клиента видят один доступный интервал до отправки подтверждений.
    for (long telegram : List.of(92002L, 92003L)) {
      mvc.perform(slots(telegram, 82001, 82001, "2030-01-15"))
          .andExpect(status().isOk()).andExpect(jsonPath("$.slots[1].startAt").value("2030-01-15T11:00:00+03:00"));
    }
    List<MvcResult> results = parallel(
        () -> mvc.perform(confirm(92002, 82001, 82001, "11:00", "race-c2")).andReturn(),
        () -> mvc.perform(confirm(92003, 82001, 82001, "11:00", "race-c3")).andReturn());
    assertEquals(List.of(201, 409), results.stream().map(r -> r.getResponse().getStatus()).sorted().toList());
    int winner = results.get(0).getResponse().getStatus() == 201 ? 0 : 1;
    MvcResult refused = results.get(1 - winner);
    assertEquals("SLOT_TAKEN", json.readTree(refused.getResponse().getContentAsString()).get("code").asString());
    assertEquals(2, fixtureAppointments());
    assertEquals(winner == 0 ? 82002L : 82003L, jdbc.queryForObject(
        "SELECT client_id FROM appointments WHERE id=?", Long.class, id(results.get(winner))));
    assertEquals(1, count("SELECT count(*) FROM appointments WHERE id=82001 AND status='CONFIRMED'"));
    System.out.println("POSTGRES S7: 201/409, rows=2, owner=winner, P1 confirmed");
  }

  @Test
  void sameKeyReturnsSamePersistedId() throws Exception {
    List<MvcResult> results = parallel(
        () -> mvc.perform(confirm(92002, 82001, 82001, "11:00", "same")).andReturn(),
        () -> mvc.perform(confirm(92002, 82001, 82001, "11:00", "same")).andReturn());
    assertEquals(List.of(200, 201), results.stream().map(r -> r.getResponse().getStatus()).sorted().toList());
    assertEquals(id(results.get(0)), id(results.get(1)));
    assertEquals(2, fixtureAppointments());
    assertEquals(1, count("SELECT count(*) FROM appointments WHERE client_id=82002 AND request_key='same'"));
    System.out.println("POSTGRES S16.3: 200/201, identical ID, rows=2");
  }

  @Test
  void simultaneousRegistrationAndDifferentParametersForSameKey() throws Exception {
    List<MvcResult> registrations = parallel(
        () -> mvc.perform(auth(get("/api/v1/services"), 92004)).andReturn(),
        () -> mvc.perform(auth(get("/api/v1/services"), 92004)).andReturn());
    assertTrue(registrations.stream().allMatch(r -> r.getResponse().getStatus() == 200));
    assertEquals(1, count("SELECT count(*) FROM users WHERE telegram_id=92004"));
    List<MvcResult> results = parallel(
        () -> mvc.perform(confirm(92002, 82001, 82001, "11:00", "different")).andReturn(),
        () -> mvc.perform(confirm(92002, 82002, 82001, "11:00", "different")).andReturn());
    assertEquals(List.of(201, 409), results.stream().map(r -> r.getResponse().getStatus()).sorted().toList());
    MvcResult refused = results.stream().filter(r -> r.getResponse().getStatus() == 409).findFirst().orElseThrow();
    assertEquals("IDEMPOTENCY_CONFLICT", json.readTree(refused.getResponse().getContentAsString()).get("code").asString());
    assertEquals(2, fixtureAppointments());
    System.out.println("POSTGRES registration=one user, different parameters=201/409 IDEMPOTENCY_CONFLICT");
  }

  @Test
  void s4SameTimeAtAnotherSpecialist() throws Exception {
    var before = snapshot();
    mvc.perform(confirm(92002, 82001, 82001, "10:30", "s4-a"))
        .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SLOT_TAKEN"));
    assertEquals(before, snapshot());
    mvc.perform(confirm(92002, 82002, 82001, "10:30", "s4-b"))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.specialistId").value(82002));
    assertEquals(2, fixtureAppointments());
    assertEquals(1, count("SELECT count(*) FROM appointments WHERE specialist_id=82002"
        + " AND client_id=82002 AND starts_at='2030-01-15 10:30+03'"));
    System.out.println("POSTGRES S4: A 409 unchanged; B 201, rows=2");
  }

  @Test
  void s6CancellationRetainsFirstTimeAndReleasesSlots() throws Exception {
    MvcResult first = mvc.perform(auth(post("/api/v1/appointments/82001/cancel"), 92001))
        .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"))
        .andExpect(jsonPath("$.cancelledAt").value("2030-01-15T09:00:00+03:00")).andReturn();
    clock.set(BASE_NOW.plusSeconds(300));
    MvcResult repeated = mvc.perform(auth(post("/api/v1/appointments/82001/cancel"), 92001))
        .andExpect(status().isOk()).andReturn();
    assertEquals(json.readTree(first.getResponse().getContentAsString()),
        json.readTree(repeated.getResponse().getContentAsString()));
    assertStarts(92002, "10:00", "10:30", "11:00", "11:30");
    assertEquals(1, fixtureAppointments());
    assertEquals(1, count("SELECT count(*) FROM appointments WHERE id=82001"
        + " AND status='CANCELLED' AND cancelled_at='2030-01-15 09:00+03'"
        + " AND starts_at='2030-01-15 10:30+03' AND ends_at='2030-01-15 11:00+03'"));
    System.out.println("POSTGRES S6: cancel 09:00, repeat 09:05 same; four slots, rows=1");
  }

  @Test
  void s12SameKeyDifferentStartFails() throws Exception {
    MvcResult first = mvc.perform(confirm(92002, 82001, 82001, "11:00", "s12"))
        .andExpect(status().isCreated()).andReturn();
    var confirmed = snapshot();
    mvc.perform(confirm(92002, 82001, 82001, "11:00", "s12"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id(first)));
    assertEquals(confirmed, snapshot());
    mvc.perform(confirm(92002, 82001, 82001, "11:30", "s12"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
    assertEquals(confirmed, snapshot());
    assertEquals(2, fixtureAppointments());
    System.out.println("POSTGRES S12.1: 201/200/409, same ID, snapshot unchanged");
  }

  @Test
  void s12RepeatAfterCancellation() throws Exception {
    long appointment = id(mvc.perform(confirm(92002, 82001, 82001, "11:00", "s12-cancel"))
        .andExpect(status().isCreated()).andReturn());
    mvc.perform(auth(post("/api/v1/appointments/{id}/cancel", appointment), 92002))
        .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
    var cancelled = snapshot();
    mvc.perform(confirm(92002, 82001, 82001, "11:00", "s12-cancel"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(appointment))
        .andExpect(jsonPath("$.status").value("CANCELLED"));
    assertEquals(cancelled, snapshot());
    assertEquals(2, fixtureAppointments());
    System.out.println("POSTGRES S12.2: 201/200/200, same ID CANCELLED");
  }

  @Test
  void s14OverlapAndAdjacentIntervals() throws Exception {
    var before = snapshot();
    mvc.perform(confirm(92002, 82001, 82002, "10:00", "s14-overlap"))
        .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SLOT_TAKEN"));
    assertEquals(before, snapshot());
    mvc.perform(confirm(92002, 82001, 82001, "10:00", "s14-adjacent"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.endAt").value("2030-01-15T10:30:00+03:00"));
    assertEquals(2, fixtureAppointments());
    assertEquals(1, count("SELECT count(*) FROM appointments WHERE client_id=82002"
        + " AND starts_at='2030-01-15 10:00+03' AND ends_at='2030-01-15 10:30+03'"));
    System.out.println("POSTGRES S14.1/2: 409 unchanged, adjacent 201, rows=2");
  }

  @Test
  void s15RebookReleasedInterval() throws Exception {
    mvc.perform(auth(post("/api/v1/appointments/82001/cancel"), 92001))
        .andExpect(status().isOk());
    long appointment = id(mvc.perform(confirm(92002, 82001, 82001, "10:30", "s15"))
        .andExpect(status().isCreated()).andReturn());
    mvc.perform(auth(get("/api/v1/appointments/me").param("scope", "history"), 92001))
        .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].id").value(82001));
    mvc.perform(auth(get("/api/v1/appointments/me"), 92002))
        .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].id").value(appointment));
    assertEquals(2, fixtureAppointments());
    assertEquals(1, count("SELECT count(*) FROM appointments WHERE specialist_id=82001"
        + " AND status='CONFIRMED' AND starts_at='2030-01-15 10:30+03'"));
    System.out.println("POSTGRES S15: P1 cancelled, P2 confirmed at 10:30, history isolated");
  }

  @Test
  void s16SequentialStaleSelectionRefreshes() throws Exception {
    assertStarts(92002, "10:00", "11:00", "11:30");
    assertStarts(92003, "10:00", "11:00", "11:30");
    mvc.perform(confirm(92002, 82001, 82001, "11:00", "s16-first"))
        .andExpect(status().isCreated());
    var confirmed = snapshot();
    mvc.perform(confirm(92003, 82001, 82001, "11:00", "s16-stale"))
        .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SLOT_TAKEN"));
    assertEquals(confirmed, snapshot());
    assertStarts(92003, "10:00", "11:30");
    assertEquals(2, fixtureAppointments());
    System.out.println("POSTGRES S16.1: both see 11:00; 201/409, refreshed 10:00,11:30");
  }

  @Test
  void s17RollbackAfterInsertBeforeCommit() throws Exception {
    var before = snapshot();
    class InjectedFailure extends RuntimeException {}
    assertThrows(InjectedFailure.class, () ->
        new TransactionTemplate(manager).executeWithoutResult(transaction -> {
          booking.createAppointment(82002, 82001, 82001,
              Instant.parse("2030-01-15T08:00:00Z"), "s17-failure");
          assertEquals(2, fixtureAppointments());
          assertEquals(1, count("SELECT count(*) FROM appointments WHERE request_key='s17-failure'"));
          throw new InjectedFailure();
        }));
    assertEquals(before, snapshot());
    assertEquals(0, count("SELECT count(*) FROM appointments WHERE request_key='s17-failure'"));
    assertStarts(92002, "10:00", "11:00", "11:30");
    System.out.println("POSTGRES S17: inserted row visible in tx; injected failure, rollback,"
        + " unchanged snapshot, 11:00 free");
  }

  private List<Map<String, Object>> snapshot() {
    return jdbc.queryForList("SELECT * FROM appointments"
        + " WHERE client_id IN (82001,82002,82003) ORDER BY id");
  }

  private void assertStarts(long telegram, String... times) throws Exception {
    MvcResult result = mvc.perform(slots(telegram, 82001, 82001, "2030-01-15"))
        .andExpect(status().isOk()).andReturn();
    var starts = json.readTree(result.getResponse().getContentAsString()).get("slots")
        .valueStream().map(row -> row.get("startAt").asString()).toList();
    assertEquals(List.of(times).stream()
        .map(time -> "2030-01-15T" + time + ":00+03:00").toList(), starts);
  }

  private List<MvcResult> parallel(Callable<MvcResult> first, Callable<MvcResult> second) throws Exception {
    var pool = Executors.newFixedThreadPool(2);
    var barrier = new CyclicBarrier(2);
    try {
      var a = pool.submit(() -> { barrier.await(10, TimeUnit.SECONDS); return first.call(); });
      var b = pool.submit(() -> { barrier.await(10, TimeUnit.SECONDS); return second.call(); });
      return List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS));
    } finally {
      pool.shutdownNow();
    }
  }

  private MockHttpServletRequestBuilder slots(long telegram, long specialist, long service, String date) {
    return auth(get("/api/v1/slots").param("specialistId", Long.toString(specialist))
        .param("serviceId", Long.toString(service)).param("date", date), telegram);
  }

  private MockHttpServletRequestBuilder confirm(long telegram, long specialist, long service, String start, String key) {
    return auth(post("/api/v1/appointments").contentType(MediaType.APPLICATION_JSON)
        .header("Idempotency-Key", key).content("""
            {"specialistId":%d,"serviceId":%d,"startAt":"2030-01-15T%s:00+03:00"}
            """.formatted(specialist, service, start)), telegram);
  }

  private static MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, long telegram) {
    return request.header(HttpHeaders.AUTHORIZATION, "Bearer synthetic-postgres-test")
        .header("X-Telegram-User-Id", telegram);
  }

  private long id(MvcResult result) throws Exception {
    return json.readTree(result.getResponse().getContentAsString()).get("id").asLong();
  }

  private int fixtureAppointments() {
    return count("SELECT count(*) FROM appointments WHERE client_id IN (82001,82002,82003)");
  }

  private int count(String query) {
    return jdbc.queryForObject(query, Integer.class);
  }
}
