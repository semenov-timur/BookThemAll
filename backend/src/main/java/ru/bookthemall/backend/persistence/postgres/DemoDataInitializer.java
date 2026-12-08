package ru.bookthemall.backend.persistence.postgres;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Заполняет лишь отдельную демонстрационную базу вымышленным каталогом. */
@Component
@Profile("demo")
public class DemoDataInitializer implements ApplicationRunner {

  private static final long FIRST_ID = 1_000_001L;
  private static final long SECOND_ID = 1_000_002L;
  private final JdbcTemplate jdbc;
  private final Clock clock;
  private final ZoneId timezone;

  public DemoDataInitializer(JdbcTemplate jdbc, Clock clock, ZoneId timezone) {
    this.jdbc = jdbc;
    this.clock = clock;
    this.timezone = timezone;
  }

  @Override
  @Transactional
  public void run(ApplicationArguments arguments) {
    if (!"bookthemall_demo".equals(jdbc.queryForObject("SELECT current_database()", String.class))) {
      throw new IllegalStateException("Демонстрационный профиль требует отдельную базу bookthemall_demo.");
    }
    // Сериализуем повторное заполнение даже при одновременном запуске двух процессов.
    jdbc.execute("SELECT pg_advisory_xact_lock(4152026)");
    insertSpecialist(FIRST_ID, "Демонстрационный специалист А");
    insertSpecialist(SECOND_ID, "Демонстрационный специалист Б");
    insertService(FIRST_ID, "Демонстрационная консультация", 30);
    insertService(SECOND_ID, "Демонстрационная расширенная консультация", 60);
    long[] ids = {FIRST_ID, SECOND_ID};
    for (long specialistId : ids) {
      for (long serviceId : ids) {
        jdbc.update("""
            INSERT INTO specialist_services (specialist_id, service_id) VALUES (?, ?)
            ON CONFLICT (specialist_id, service_id) DO NOTHING
            """, specialistId, serviceId);
      }
    }
    LocalDate firstDay = LocalDate.now(clock.withZone(timezone)).plusDays(1);
    for (int day = 0; day < 7; day++) {
      LocalDate date = firstDay.plusDays(day);
      for (int index = 0; index < ids.length; index++) {
        long id = 10_000_000L + date.toEpochDay() * 2 + index;
        var start = date.atTime(9, 0).atZone(timezone).toOffsetDateTime();
        var end = date.atTime(17, 0).atZone(timezone).toOffsetDateTime();
        jdbc.update("""
            INSERT INTO work_intervals (id, specialist_id, starts_at, ends_at) VALUES (?, ?, ?, ?)
            ON CONFLICT (id) DO NOTHING
            """, id, ids[index], start, end);
        requireMatching("""
            SELECT count(*) FROM work_intervals
            WHERE id = ? AND specialist_id = ? AND starts_at = ? AND ends_at = ?
            """, id, ids[index], start, end);
      }
    }
  }

  private void insertSpecialist(long id, String name) {
    jdbc.update("""
        INSERT INTO specialists (id, display_name) VALUES (?, ?) ON CONFLICT (id) DO NOTHING
        """, id, name);
    requireMatching("SELECT count(*) FROM specialists WHERE id = ? AND display_name = ?", id, name);
  }

  private void insertService(long id, String name, int duration) {
    jdbc.update("""
        INSERT INTO services (id, name, duration_minutes) VALUES (?, ?, ?)
        ON CONFLICT (id) DO NOTHING
        """, id, name, duration);
    requireMatching("SELECT count(*) FROM services WHERE id = ? AND name = ? AND duration_minutes = ?",
        id, name, duration);
  }

  private void requireMatching(String query, Object... parameters) {
    if (!Integer.valueOf(1).equals(jdbc.queryForObject(query, Integer.class, parameters))) {
      throw new IllegalStateException("Идентификатор демонстрационных данных занят.");
    }
  }
}
