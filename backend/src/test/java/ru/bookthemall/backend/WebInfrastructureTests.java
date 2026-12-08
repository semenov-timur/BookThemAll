package ru.bookthemall.backend;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@ActiveProfiles("memory")
@SpringBootTest
@AutoConfigureMockMvc
@Import(WebInfrastructureTests.ProbeController.class)
class WebInfrastructureTests {

  @Autowired
  private MockMvc mockMvc;

  @Test
  void validJsonReturnsResponse() throws Exception {
    mockMvc.perform(post("/__test__/validation")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"value\":\"пример\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.value").value("пример"));
  }

  @Test
  void blankValueIsRejected() throws Exception {
    mockMvc.perform(post("/__test__/validation")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"value\":\"   \"}"))
        .andExpect(status().isBadRequest());
  }

  @TestComponent
  @RestController
  static class ProbeController {

    @PostMapping("/__test__/validation")
    public ProbeRequest echo(@Valid @RequestBody ProbeRequest request) {
      return request;
    }
  }

  public record ProbeRequest(@NotBlank String value) {}
}
