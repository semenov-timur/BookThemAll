package ru.bookthemall.backend.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static ru.bookthemall.backend.application.SharedScenarioTests.instant;
import static ru.bookthemall.backend.application.SharedScenarioTests.readFixture;
import static ru.bookthemall.backend.application.SharedScenarioTests.sortedRows;
import static ru.bookthemall.backend.application.SharedScenarioTests.text;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.availability.ApplicationAvailabilityBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import ru.bookthemall.backend.application.SharedScenarioTests.Fixture;
import ru.bookthemall.backend.web.ApiConfiguration;
import ru.bookthemall.backend.web.ApiExceptionHandler;
import ru.bookthemall.backend.web.BookingController;
import ru.bookthemall.backend.web.ServiceAuthenticationInterceptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** HTTP-проверки с отдельным хранилищем для каждого примера. */
class HttpApiScenarioTests {

  private static final JsonMapper JSON = new ApiConfiguration().jsonMapper();
  private static final String TOKEN = "synthetic-service-secret";
  private static final Set<String> DEFERRED = Set.of("S7", "S16.3", "S18.1");

  static Stream<Arguments> sequentialCases() throws IOException {
    return readFixture("cases.json").valueStream()
        .filter(scenario -> text(scenario, "id").equals("S4")
            || scenario.required("checks").valueStream()
                .anyMatch(layer -> layer.asString().equals("api")))
        .filter(scenario -> !DEFERRED.contains(text(scenario, "id")))
        .map(scenario -> Arguments.of(text(scenario, "id"), scenario));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("sequentialCases")
  void sequentialHttpCase(String caseId, JsonNode scenario) throws Exception {
    ObjectNode state = (ObjectNode) readFixture("base.json");
    state.setAll((ObjectNode) scenario.required("setup"));
    Fixture fixture = new Fixture(state);
    Instant now = instant(state, "now");
    JsonNode steps = scenario.required("steps");
    JsonNode expectations = scenario.required("expected").required("steps");
    JsonNode previousBody = null;
    for (int i = 0; i < steps.size(); i++) {
      JsonNode step = steps.required(i);
      JsonNode expected = expectations.required(i);
      if (step.has("now")) {
        now = instant(step, "now");
      }
      ArrayNode before = fixture.snapshot();
      Call call = call(fixture, state, step);
      HttpResult actual = perform(mvc(fixture, now), call);
      String label = caseId + " step " + (i + 1);
      checkResult(fixture, state, step, expected, before, actual, label);
      if ((caseId.equals("S5") || caseId.equals("S6")) && i == 1) {
        assertEquals(previousBody, actual.body(), label + ", повтор ответа");
      }
      previousBody = actual.body();
      trace(caseId, i + 1, call, actual);
    }
  }

  @Test
  void parallelHttpCommandsInMemory() throws Exception {
    for (String caseId : List.of("S7", "S16.3")) {
      JsonNode scenario = readFixture("cases.json").valueStream()
          .filter(item -> text(item, "id").equals(caseId)).findFirst().orElseThrow();
      ObjectNode state = (ObjectNode) readFixture("base.json");
      state.setAll((ObjectNode) scenario.required("setup"));
      Fixture fixture = new Fixture(state);
      JsonNode requests = scenario.required("steps").required(0).required("requests");
      ObjectNode first = requestStep(requests.required(0));
      ObjectNode second = requestStep(requests.required(1));
      Call one = call(fixture, state, first);
      Call two = call(fixture, state, second);
      MockMvc mvc = mvc(fixture, instant(state, "now"));
      var executor = Executors.newFixedThreadPool(2);
      CountDownLatch ready = new CountDownLatch(2);
      CountDownLatch start = new CountDownLatch(1);
      List<HttpResult> results;
      try {
        var a = executor.submit(() -> {
          ready.countDown();
          start.await();
          return perform(mvc, one);
        });
        var b = executor.submit(() -> {
          ready.countDown();
          start.await();
          return perform(mvc, two);
        });
        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();
        results = List.of(a.get(5, TimeUnit.SECONDS), b.get(5, TimeUnit.SECONDS));
      } finally {
        executor.shutdownNow();
      }
      JsonNode alternative = scenario.required("expected").required("steps").required(0)
          .required("one_of").valueStream().filter(option -> {
            JsonNode expected = option.required("result").required("responses");
            return expected.required(0).required("http_status").asInt() == results.get(0).status()
                && expected.required(1).required("http_status").asInt() == results.get(1).status();
          }).findFirst().orElseThrow();
      JsonNode expectedResponses = alternative.required("result").required("responses");
      ArrayNode expectedState = sortedRows(alternative.required("appointments"));
      // Привязываем ID победившего запроса до проверки возможного повтора.
      for (int i = 0; i < results.size(); i++) {
        if (results.get(i).status() == 201) {
          fixture.bindNewAppointment(text(expectedResponses.required(i), "appointment_id"),
              results.get(i).body().required("id").asLong(), caseId);
        }
      }
      for (int i = 0; i < results.size(); i++) {
        assertBody(fixture, state, i == 0 ? first : second, expectedResponses.required(i),
            expectedState, results.get(i), caseId);
        trace(caseId, i + 1, i == 0 ? one : two, results.get(i));
      }
      assertEquals(expectedState, fixture.snapshot(), caseId);
      fixture.checkConfirmedBySpecialist(expectedState, caseId);
    }
  }

  @Test
  void dialogHappyPathResponses() throws Exception {
    ObjectNode state = (ObjectNode) readFixture("base.json");
    Fixture fixture = new Fixture(state);
    MockMvc mvc = mvc(fixture, instant(state, "now"));
    List<Call> calls = List.of(
        new Call("GET", "/api/v1/services", authorized(get("/api/v1/services"), 10002)),
        new Call("GET", "/api/v1/specialists",
            authorized(get("/api/v1/specialists").param("serviceId", "2"), 10002)),
        new Call("GET", "/api/v1/slots", authorized(get("/api/v1/slots")
            .param("serviceId", "2").param("specialistId", "1")
            .param("date", "2030-01-15"), 10002)),
        new Call("POST", "/api/v1/appointments", authorized(post("/api/v1/appointments")
            .header("Idempotency-Key", "dialog-key").contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"serviceId":2,"specialistId":1,"startAt":"2030-01-15T11:00:00+03:00"}
                """),
            10002)),
        new Call("GET", "/api/v1/appointments/me",
            authorized(get("/api/v1/appointments/me"), 10002)),
        new Call("POST", "/api/v1/appointments/{id}/cancel",
            authorized(post("/api/v1/appointments/2/cancel"), 10002)),
        new Call("GET", "/api/v1/appointments/me",
            authorized(get("/api/v1/appointments/me"), 10002)),
        new Call("GET", "/api/v1/appointments/me",
            authorized(get("/api/v1/appointments/me").param("scope", "history"), 10002)),
        new Call("GET", "/api/v1/slots", authorized(get("/api/v1/slots")
            .param("serviceId", "2").param("specialistId", "1")
            .param("date", "2030-01-19"), 10002)));
    List<HttpResult> results = new ArrayList<>();
    for (int i = 0; i < calls.size(); i++) {
      HttpResult result = perform(mvc, calls.get(i));
      assertEquals(i == 3 ? 201 : 200, result.status());
      trace("DIALOG", i + 1, calls.get(i), result);
      results.add(result);
    }
    assertEquals(results.get(3).body(), results.get(4).body().required(0));
    assertEquals("CANCELLED", text(results.get(5).body(), "status"));
    assertTrue(results.get(6).body().isEmpty());
    assertEquals(results.get(5).body(), results.get(7).body().required(0));
    assertTrue(results.get(8).body().required("slots").isEmpty());
    assertEquals(2, fixture.repository().findByClientId(2).get(0).id());
  }

  static MockMvc mvc(Fixture fixture, Instant now) {
    BookingApplicationService service = new BookingApplicationService(
        fixture.repository(), fixture.repository(), fixture.repository(),
        Clock.fixed(now, fixture.timezone()), fixture.timezone());
    ServiceAuthenticationInterceptor authentication =
        new ServiceAuthenticationInterceptor(fixture.repository(), TOKEN);
    return MockMvcBuilders.standaloneSetup(new BookingController(
            service, service, authentication, new ApplicationAvailabilityBean()))
        .setControllerAdvice(new ApiExceptionHandler())
        .addInterceptors(authentication)
        .setMessageConverters(new JacksonJsonHttpMessageConverter(JSON))
        .build();
  }

  static MockHttpServletRequestBuilder authorized(MockHttpServletRequestBuilder request, long id) {
    return request.header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN)
        .header("X-Telegram-User-Id", id);
  }

  private static ObjectNode requestStep(JsonNode request) {
    return ((ObjectNode) request.deepCopy()).put("operation", "create_appointment");
  }

  private static Call call(Fixture fixture, JsonNode state, JsonNode step) {
    String operation = text(step, "operation");
    Call call = switch (operation) {
      case "list_services" -> new Call("GET", "/api/v1/services", get("/api/v1/services"));
      case "list_specialists" -> new Call("GET", "/api/v1/specialists", get("/api/v1/specialists")
          .param("serviceId", Long.toString(fixture.id("services", step, "service_id"))));
      case "available_slots" -> new Call("GET", "/api/v1/slots", get("/api/v1/slots")
          .param("serviceId", Long.toString(fixture.id("services", step, "service_id")))
          .param("specialistId", Long.toString(fixture.id("specialists", step, "specialist_id")))
          .param("date", text(step, "date")));
      case "create_appointment" -> {
        ObjectNode body = JSON.createObjectNode()
            .put("serviceId", fixture.id("services", step, "service_id"))
            .put("specialistId", fixture.id("specialists", step, "specialist_id"))
            .put("startAt", text(step, "starts_at"));
        yield new Call("POST", "/api/v1/appointments", post("/api/v1/appointments")
            .contentType(MediaType.APPLICATION_JSON).content(body.toString())
            .header("Idempotency-Key", text(step, "request_key")));
      }
      case "list_appointments" -> new Call("GET", "/api/v1/appointments/me",
          get("/api/v1/appointments/me").param("scope", text(step, "scope")));
      case "cancel_appointment" -> new Call("POST", "/api/v1/appointments/{id}/cancel",
          post("/api/v1/appointments/{id}/cancel",
              fixture.id("appointments", step, "appointment_id")));
      default -> throw new AssertionError(operation);
    };
    long sender = row(state.required("users"), text(step, "client_id"))
        .required("telegram_id").asLong();
    if (step.path("trusted_service").asBoolean(true)) {
      authorized(call.request(), sender);
    } else {
      call.request().header("X-Telegram-User-Id", sender);
    }
    return call;
  }

  private static void checkResult(
      Fixture fixture, JsonNode state, JsonNode step, JsonNode expected, ArrayNode before,
      HttpResult actual, String label) {
    JsonNode result = expected.required("result");
    assertEquals(result.required("http_status").asInt(), actual.status(), label);
    if (actual.status() == 201) {
      fixture.bindNewAppointment(text(result, "appointment_id"),
          actual.body().required("id").asLong(), label);
    }
    JsonNode rows = expected.required("appointments");
    if (rows.isString()) {
      assertEquals("unchanged", rows.asString(), label);
    }
    ArrayNode expectedState = rows.isString() ? before : sortedRows(rows);
    assertBody(fixture, state, step, result, expectedState, actual, label);
    assertEquals(expectedState, fixture.snapshot(), label);
    fixture.checkConfirmedBySpecialist(expectedState, label);
  }

  private static void assertBody(
      Fixture fixture, JsonNode state, JsonNode step, JsonNode result, ArrayNode expectedState,
      HttpResult actual, String label) {
    assertEquals(result.required("http_status").asInt(), actual.status(), label);
    if (actual.status() >= 400) {
      assertEquals(Set.of("code", "message"), actual.body().propertyStream()
          .map(Map.Entry::getKey).collect(Collectors.toSet()), label);
      assertEquals(text(result, "code"), text(actual.body(), "code"), label);
      assertTrue(actual.body().required("message").isString(), label);
      assertTrue(!text(actual.body(), "message").isBlank(), label);
      if (actual.status() == 401) {
        assertEquals("Bearer", actual.challenge(), label);
      }
      return;
    }
    JsonNode expectedBody = switch (text(step, "operation")) {
      case "available_slots" -> {
        ObjectNode body = JSON.createObjectNode().put("timezone", text(result, "timezone"));
        ArrayNode slots = body.putArray("slots");
        int duration = row(state.required("services"), text(step, "service_id"))
            .required("duration_minutes").asInt();
        for (JsonNode value : result.required("starts_at")) {
          String start = value.asString();
          String end = OffsetDateTime.parse(start).toInstant().plus(Duration.ofMinutes(duration))
              .atZone(fixture.timezone()).toOffsetDateTime()
              .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
          slots.add(JSON.createObjectNode().put("startAt", start).put("endAt", end));
        }
        yield body;
      }
      case "create_appointment", "cancel_appointment" ->
          appointmentBody(fixture, state, row(expectedState, text(result, "appointment_id")));
      case "list_appointments" -> {
        ArrayNode records = JSON.createArrayNode();
        for (JsonNode alias : result.required("appointment_ids")) {
          records.add(appointmentBody(fixture, state, row(expectedState, alias.asString())));
        }
        yield records;
      }
      case "list_services" -> {
        ArrayNode records = JSON.createArrayNode();
        for (JsonNode alias : result.required("service_ids")) {
          JsonNode service = row(state.required("services"), alias.asString());
          records.add(JSON.createObjectNode().put("id", fixture.id("services", service, "id"))
              .put("name", text(service, "name"))
              .put("durationMinutes", service.required("duration_minutes").asInt()));
        }
        yield records;
      }
      case "list_specialists" -> {
        ArrayNode records = JSON.createArrayNode();
        for (JsonNode alias : result.required("specialist_ids")) {
          JsonNode specialist = row(state.required("specialists"), alias.asString());
          records.add(JSON.createObjectNode()
              .put("id", fixture.id("specialists", specialist, "id"))
              .put("displayName", text(specialist, "display_name")));
        }
        yield records;
      }
      default -> throw new AssertionError(step);
    };
    assertEquals(JSON.readTree(expectedBody.toString()), actual.body(), label);
  }

  private static ObjectNode appointmentBody(Fixture fixture, JsonNode state, JsonNode row) {
    return JSON.createObjectNode().put("id", fixture.id("appointments", row, "id"))
        .put("specialistId", fixture.id("specialists", row, "specialist_id"))
        .put("specialistName", text(row(state.required("specialists"), text(row, "specialist_id")),
            "display_name"))
        .put("serviceId", fixture.id("services", row, "service_id"))
        .put("serviceName", text(row(state.required("services"), text(row, "service_id")), "name"))
        .put("startAt", text(row, "starts_at")).put("endAt", text(row, "ends_at"))
        .put("status", text(row, "status")).put("createdAt", text(row, "created_at"))
        .set("cancelledAt", row.required("cancelled_at"));
  }

  private static JsonNode row(JsonNode rows, String id) {
    return rows.valueStream().filter(row -> text(row, "id").equals(id)).findFirst().orElseThrow();
  }

  static HttpResult perform(MockMvc mvc, Call call) throws Exception {
    MvcResult result = mvc.perform(call.request()).andReturn();
    assertNotNull(result.getResponse().getContentType());
    assertTrue(result.getResponse().getContentType().startsWith("application/json"));
    return new HttpResult(result.getResponse().getStatus(),
        JSON.readTree(result.getResponse().getContentAsByteArray()),
        result.getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE));
  }

  static void trace(String caseId, int step, Call call, HttpResult result) {
    ObjectNode event = JSON.createObjectNode().put("case", caseId).put("step", step)
        .put("method", call.method()).put("path", call.path()).put("status", result.status())
        .set("body", result.body());
    if (result.challenge() != null) {
      event.put("wwwAuthenticate", result.challenge());
    }
    System.out.println("API " + event);
  }

  record Call(String method, String path, MockHttpServletRequestBuilder request) {}

  record HttpResult(int status, JsonNode body, String challenge) {}
}
