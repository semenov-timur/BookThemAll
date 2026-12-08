package ru.bookthemall.backend.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;

import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import ru.bookthemall.backend.BookThemAllBackendApplication;

@EnabledIfEnvironmentVariable(named = "BOOKTHEMALL_TEST_DB_URL", matches = ".+")
class PostgresOrmTests {

  @Test
  void validatesAllSixEntitiesWithoutRecreatingSchema() {
    String url = System.getenv("BOOKTHEMALL_TEST_DB_URL");
    try (var context = new SpringApplicationBuilder(BookThemAllBackendApplication.class)
        .profiles("postgres")
        .web(WebApplicationType.NONE)
        .run("--spring.datasource.url=" + url)) {
      assertEquals("validate", context.getEnvironment().getProperty("spring.jpa.hibernate.ddl-auto"));
      assertEquals(6, context.getBean(EntityManagerFactory.class).getMetamodel().getEntities().size());
      assertEquals(2, context.getBean(JdbcTemplate.class).queryForObject(
          "SELECT count(*) FROM flyway_schema_history WHERE success", Integer.class));
      System.out.println("ORM validated=6 ddl-auto=validate migrations=2");
    }
  }
}
