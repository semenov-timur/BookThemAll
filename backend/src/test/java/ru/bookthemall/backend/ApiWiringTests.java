package ru.bookthemall.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import ru.bookthemall.backend.ports.CatalogRepository;

@ActiveProfiles("memory")
@SpringBootTest(properties = "bookthemall.service-token=synthetic-wiring-secret")
@AutoConfigureMockMvc
class ApiWiringTests {

  @Autowired
  private MockMvc mvc;

  @Autowired
  private CatalogRepository catalog;

  @Autowired
  private ApplicationContext context;

  @Test
  void readinessRejectsUntilApplicationIsReady() throws Exception {
    AvailabilityChangeEvent.publish(context, ReadinessState.REFUSING_TRAFFIC);
    try {
      mvc.perform(get("/api/v1/health"))
          .andExpect(status().isServiceUnavailable())
          .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
    } finally {
      AvailabilityChangeEvent.publish(context, ReadinessState.ACCEPTING_TRAFFIC);
    }
    mvc.perform(get("/api/v1/health"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
  }

  @Test
  void configuredContextExposesHealthAndProtectedRoutes() throws Exception {
    mvc.perform(get("/api/v1/health"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
    mvc.perform(get("/api/v1/services"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    mvc.perform(get("/api/v1/services")
            .header(HttpHeaders.AUTHORIZATION, "Bearer synthetic-wiring-secret")
            .header("X-Telegram-User-Id", 50001))
        .andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
    long client = catalog.findClientByTelegramId(50001).orElseThrow().id();
    mvc.perform(get("/api/v1/appointments/me")
            .header(HttpHeaders.AUTHORIZATION, "Bearer synthetic-wiring-secret")
            .header("X-Telegram-User-Id", 50001))
        .andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
    assertEquals(client, catalog.findClientByTelegramId(50001).orElseThrow().id());

    mvc.perform(post("/api/v1/appointments").contentType(MediaType.APPLICATION_JSON)
            .header(HttpHeaders.AUTHORIZATION, "Bearer synthetic-wiring-secret")
            .header("X-Telegram-User-Id", 50001).header("Idempotency-Key", "wiring")
            .content("""
                {"serviceId":1,"specialistId":1,"startAt":"2030-01-15T11:00:00+03:00","clientId":2}
                """))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
        .andExpect(jsonPath("$.message").value("Недопустимые входные данные."));
  }
}
