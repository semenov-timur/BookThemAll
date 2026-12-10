package ru.bookthemall.backend.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static ru.bookthemall.backend.application.HttpApiScenarioTests.authorized;
import static ru.bookthemall.backend.application.HttpApiScenarioTests.mvc;
import static ru.bookthemall.backend.application.HttpApiScenarioTests.perform;
import static ru.bookthemall.backend.application.HttpApiScenarioTests.trace;
import static ru.bookthemall.backend.application.SharedScenarioTests.instant;
import static ru.bookthemall.backend.application.SharedScenarioTests.readFixture;
import static ru.bookthemall.backend.application.SharedScenarioTests.text;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.availability.ApplicationAvailabilityBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import ru.bookthemall.backend.application.AvailabilityService.AvailableSlots;
import ru.bookthemall.backend.application.AvailabilityService.ServiceView;
import ru.bookthemall.backend.application.AvailabilityService.SpecialistView;
import ru.bookthemall.backend.application.HttpApiScenarioTests.Call;
import ru.bookthemall.backend.application.HttpApiScenarioTests.HttpResult;
import ru.bookthemall.backend.application.SharedScenarioTests.Fixture;
import ru.bookthemall.backend.web.ApiConfiguration;
import ru.bookthemall.backend.web.ApiExceptionHandler;
import ru.bookthemall.backend.web.BookingController;
import ru.bookthemall.backend.web.ServiceAuthenticationInterceptor;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class HttpApiBoundaryTests {

  private static final String CONFIRM = "/api/v1/appointments";
  private static final String VALID = """
      {"serviceId":2,"specialistId":1,"startAt":"2030-01-15T11:00:00+03:00"}
      """;

  private Fixture fixture;
  private MockMvc mvc;
  private ArrayNode initial;

  @BeforeEach
  void restore() throws Exception {
    ObjectNode state = (ObjectNode) readFixture("base.json");
    fixture = new Fixture(state);
    mvc = mvc(fixture, instant(state, "now"));
    initial = fixture.snapshot();
  }

  @Test
  void allBusinessRoutesRequireSecretBeforeSenderAndBody() throws Exception {
    List<Call> calls = List.of(
        new Call("GET", "/api/v1/services", get("/api/v1/services")),
        new Call("GET", "/api/v1/specialists", get("/api/v1/specialists")),
        new Call("GET", "/api/v1/slots", get("/api/v1/slots")),
        new Call("POST", CONFIRM, post(CONFIRM).content("{")),
        new Call("GET", "/api/v1/appointments/me", get("/api/v1/appointments/me")),
        new Call("POST", "/api/v1/appointments/{id}/cancel", post("/api/v1/appointments/1/cancel")),
        new Call("GET", "/api/v1/services",
            get("/api/v1/services").header(HttpHeaders.AUTHORIZATION, "Bearer invalid")
                .header("X-Telegram-User-Id", 12345)),
        new Call("GET", "/api/v1/services",
            authorized(get("/api/v1/services"), 12345)
                .header(HttpHeaders.AUTHORIZATION, "Bearer invalid")));
    for (int i = 0; i < calls.size(); i++) {
      error("AUTH", i + 1, calls.get(i), 401, "UNAUTHENTICATED");
    }
    assertTrue(fixture.repository().findClientByTelegramId(12345).isEmpty());
  }

  @Test
  void invalidSenderIsRejectedAfterAuthentication() throws Exception {
    List<MockHttpServletRequestBuilder> requests = List.of(
        authorized(get("/api/v1/services"), 0),
        authorized(get("/api/v1/services"), -1),
        authorized(get("/api/v1/services"), 10002).header("X-Telegram-User-Id", 10003),
        authorized(get("/api/v1/services"), 10002).header("X-Telegram-User-Id", "bad"));
    for (int i = 0; i < requests.size(); i++) {
      error("SENDER", i + 1, new Call("GET", "/api/v1/services", requests.get(i)),
          400, "INVALID_INPUT");
    }
    MockHttpServletRequestBuilder missing = get("/api/v1/services")
        .header(HttpHeaders.AUTHORIZATION, "Bearer synthetic-service-secret");
    error("SENDER", 5, new Call("GET", "/api/v1/services", missing),
        400, "INVALID_INPUT");
    error("SENDER", 6, new Call("GET", "/api/v1/services", get("/api/v1/services")
        .header(HttpHeaders.AUTHORIZATION, "Bearer synthetic-service-secret")
        .header("X-Telegram-User-Id", "9223372036854775808")), 400, "INVALID_INPUT");
  }

  @Test
  void invalidJsonAndKeysCannotCreateAnAppointment() throws Exception {
    List<String> invalid = List.of(
        "{}",
        "{\"serviceId\":2,\"specialistId\":1}",
        "{\"serviceId\":null,\"specialistId\":1,\"startAt\":\"2030-01-15T11:00:00+03:00\"}",
        VALID.replace("\"serviceId\":2", "\"serviceId\":0"),
        VALID.replace("\"specialistId\":1", "\"specialistId\":-1"),
        VALID.replace("\"serviceId\":2", "\"serviceId\":9223372036854775808"),
        VALID.replace("\"serviceId\":2", "\"serviceId\":2.5"),
        VALID.replace("\"serviceId\":2", "\"serviceId\":\"2\""),
        VALID.replace("\"serviceId\":2", "\"serviceId\":true"),
        VALID.replace("\"serviceId\":2", "\"serviceId\":2,\"serviceId\":1"),
        VALID.replace("{", "{\"clientId\":1,"),
        VALID.replace("{", "{\"endAt\":\"2030-01-15T12:00:00+03:00\","),
        VALID.replace("{", "{\"status\":\"CONFIRMED\","),
        VALID.replace("+03:00", ""),
        VALID.replace("+03:00", "+18:01"),
        VALID.replace("2030-01-15", "2030-02-30"),
        VALID.replace("11:00:00", "11:00"),
        VALID + "{}",
        "{",
        "null");
    int index = 0;
    for (String body : invalid) {
      error("JSON", ++index, new Call("POST", CONFIRM, authorized(post(CONFIRM), 10002)
          .header("Idempotency-Key", "invalid-" + index)
          .contentType(MediaType.APPLICATION_JSON).content(body)), 400, "INVALID_INPUT");
    }
    error("JSON", ++index, new Call("POST", CONFIRM, authorized(post(CONFIRM), 10002)
        .header("Idempotency-Key", "missing").contentType(MediaType.APPLICATION_JSON)),
        400, "INVALID_INPUT");
    error("JSON", ++index, new Call("POST", CONFIRM, authorized(post(CONFIRM), 10002)
        .header("Idempotency-Key", "media").contentType(MediaType.TEXT_PLAIN).content(VALID)),
        400, "INVALID_INPUT");
    index = 0;
    for (String key : List.of("", "two words", "x".repeat(129), "ключ")) {
      error("KEY", ++index, new Call("POST", CONFIRM,
          confirmation().header("Idempotency-Key", key)), 400, "INVALID_INPUT");
    }
    error("KEY", ++index, new Call("POST", CONFIRM, confirmation()), 400, "INVALID_INPUT");
    error("KEY", ++index, new Call("POST", CONFIRM,
        confirmation().header("Idempotency-Key", "one", "two")), 400, "INVALID_INPUT");
  }

  @Test
  void invalidQueryPathAndScopeAreRejected() throws Exception {
    List<Call> calls = List.of(
        new Call("GET", "/api/v1/specialists", authorized(get("/api/v1/specialists"), 10002)),
        new Call("GET", "/api/v1/specialists",
            authorized(get("/api/v1/specialists").param("serviceId", "0"), 10002)),
        new Call("GET", "/api/v1/slots", slots("2030-02-30")),
        new Call("GET", "/api/v1/slots", slots("2030-1-15")),
        new Call("GET", "/api/v1/slots", slots("2030-01-15\n")),
        new Call("GET", "/api/v1/appointments/me",
            authorized(get("/api/v1/appointments/me").param("scope", ""), 10002)),
        new Call("GET", "/api/v1/appointments/me",
            authorized(get("/api/v1/appointments/me").param("scope", "FUTURE"), 10002)),
        new Call("POST", "/api/v1/appointments/{id}/cancel",
            authorized(post("/api/v1/appointments/0/cancel"), 10002)),
        new Call("POST", "/api/v1/appointments/{id}/cancel",
            authorized(post("/api/v1/appointments/9223372036854775808/cancel"), 10002)));
    for (int i = 0; i < calls.size(); i++) {
      error("INPUT", i + 1, calls.get(i), 400, "INVALID_INPUT");
    }
  }

  @Test
  void parallelRegistrationUsesOneInternalIdentity() throws Exception {
    long sender = 12345;
    var executor = Executors.newFixedThreadPool(2);
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch start = new CountDownLatch(1);
    try {
      var a = executor.submit(() -> {
        ready.countDown();
        start.await();
        return mvc.perform(authorized(get("/api/v1/appointments/me"), sender))
            .andReturn().getResponse().getStatus();
      });
      var b = executor.submit(() -> {
        ready.countDown();
        start.await();
        return mvc.perform(authorized(get("/api/v1/appointments/me"), sender))
            .andReturn().getResponse().getStatus();
      });
      assertTrue(ready.await(5, TimeUnit.SECONDS));
      start.countDown();
      assertEquals(200, a.get(5, TimeUnit.SECONDS));
      assertEquals(200, b.get(5, TimeUnit.SECONDS));
    } finally {
      executor.shutdownNow();
    }
    long id = fixture.repository().findClientByTelegramId(sender).orElseThrow().id();
    assertEquals(4, id);
    HttpResult repeated = perform(mvc, new Call("GET", "/api/v1/appointments/me",
        authorized(get("/api/v1/appointments/me"), sender)));
    assertEquals(200, repeated.status());
    assertTrue(repeated.body().isEmpty());
    assertEquals(id, fixture.repository().getOrCreateClient(sender).id());
    long next = fixture.repository().getOrCreateClient(sender + 1).id();
    assertEquals(id + 1, next);
    assertTrue(fixture.repository().findByClientId(id).isEmpty());
    assertTrue(fixture.repository().findByClientId(next).isEmpty());
    assertEquals(initial, fixture.snapshot());
  }

  @Test
  void serviceFailureReturnsSafe503() throws Exception {
    AvailabilityService failed = new AvailabilityService() {
      @Override
      public List<ServiceView> listServices() {
        throw new IllegalStateException("internal database detail");
      }

      @Override
      public List<SpecialistView> listSpecialists(long serviceId) {
        throw new UnsupportedOperationException();
      }

      @Override
      public AvailableSlots availableSlots(long specialistId, long serviceId, LocalDate date) {
        throw new UnsupportedOperationException();
      }
    };
    BookingApplicationService booking = new BookingApplicationService(
        fixture.repository(), fixture.repository(), fixture.repository(),
        Clock.systemUTC(), fixture.timezone());
    ServiceAuthenticationInterceptor authentication =
        new ServiceAuthenticationInterceptor(fixture.repository(), "synthetic-service-secret");
    MockMvc failing = MockMvcBuilders.standaloneSetup(
            new BookingController(
                failed, booking, authentication, new ApplicationAvailabilityBean()))
        .setControllerAdvice(new ApiExceptionHandler()).addInterceptors(authentication)
        .setMessageConverters(
            new JacksonJsonHttpMessageConverter(new ApiConfiguration().jsonMapper()))
        .build();
    Call call = new Call("GET", "/api/v1/services", authorized(get("/api/v1/services"), 10002));
    HttpResult result = perform(failing, call);
    assertEquals(503, result.status());
    assertEquals("SERVICE_UNAVAILABLE", text(result.body(), "code"));
    assertEquals("Сервис временно недоступен.", text(result.body(), "message"));
    assertFalse(result.body().toString().contains("internal database detail"));
    assertEquals(initial, fixture.snapshot());
    trace("FAILURE", 1, call, result);
  }

  private void error(String name, int index, Call call, int status, String code) throws Exception {
    HttpResult result = perform(mvc, call);
    assertEquals(status, result.status(), name + " " + index);
    assertEquals(code, text(result.body(), "code"), name + " " + index);
    assertEquals(Set.of("code", "message"), result.body().propertyStream()
        .map(Map.Entry::getKey).collect(Collectors.toSet()));
    if (status == 401) {
      assertEquals("Bearer", result.challenge());
    }
    assertEquals(initial, fixture.snapshot(), name + " " + index);
    trace(name, index, call, result);
  }

  private static MockHttpServletRequestBuilder confirmation() {
    return authorized(post(CONFIRM), 10002).contentType(MediaType.APPLICATION_JSON).content(VALID);
  }

  private static MockHttpServletRequestBuilder slots(String date) {
    return authorized(get("/api/v1/slots"), 10002).param("serviceId", "2")
        .param("specialistId", "1").param("date", date);
  }
}
