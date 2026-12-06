package ru.bookthemall.backend;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class BookThemAllBackendApplicationTests {

  @Autowired
  private Validator validator;

  @Autowired
  private MockMvc mockMvc;

  @Test
  void contextLoadsWithValidation() {
    assertNotNull(validator);
  }

  @Test
  void testProbeIsAbsentFromApplicationContext() throws Exception {
    mockMvc.perform(post("/__test__/validation")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"value\":\"пример\"}"))
        .andExpect(status().isNotFound());
  }
}
