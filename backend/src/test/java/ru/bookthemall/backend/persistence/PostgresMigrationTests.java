package ru.bookthemall.backend.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/** Испытания схемы на выделенной PostgreSQL, указанной исключительно для тестов. */
@EnabledIfEnvironmentVariable(named = "BOOKTHEMALL_TEST_DB_URL", matches = ".+")
class PostgresMigrationTests {

  @Test
  void migrationAndDatabaseConstraints() throws SQLException {
    String url = System.getenv("BOOKTHEMALL_TEST_DB_URL");
    String user = System.getenv().getOrDefault("POSTGRES_USER", "bookthemall");
    String password = System.getenv("POSTGRES_PASSWORD");
    Flyway flyway = Flyway.configure().dataSource(url, user, password).load();
    int first = flyway.migrate().migrationsExecuted;
    assertEquals(0, flyway.migrate().migrationsExecuted);
    flyway.validate();
    System.out.println("MIGRATIONS first=" + first + " repeat=0");

    try (Connection connection = DriverManager.getConnection(url, user, password);
         Statement sql = connection.createStatement()) {
      assertEquals(2, count(sql, "SELECT count(*) FROM flyway_schema_history WHERE success"));
      assertEquals(6, count(sql, """
          SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public'
          AND table_name IN ('users','specialists','services','specialist_services',
                             'work_intervals','appointments')
          """));
      connection.setAutoCommit(false);
      try {
        sql.executeUpdate("INSERT INTO users (id,telegram_id) VALUES (81001,81001),(81002,81002)");
        sql.executeUpdate("INSERT INTO specialists (id,display_name) VALUES (81001,'Тест А'),(81002,'Тест Б')");
        sql.executeUpdate("INSERT INTO services (id,name,duration_minutes) VALUES (81001,'30',30),(81002,'60',60)");
        sql.executeUpdate("INSERT INTO specialist_services (specialist_id,service_id) VALUES (81001,81001),(81001,81002),(81002,81001)");
        sql.executeUpdate("INSERT INTO work_intervals (specialist_id,starts_at,ends_at) VALUES (81001,'2030-01-15 10:00+03','2030-01-15 12:00+03')");
        sql.executeUpdate(appointment(81001, 81001, 81001, "10:30", "11:00", "CONFIRMED", "p1"));
        reject(connection, sql, "23P01", appointment(81002, 81001, 81002, "10:00", "11:00", "CONFIRMED", "overlap"));
        sql.executeUpdate(appointment(81002, 81001, 81001, "10:00", "10:30", "CONFIRMED", "adjacent"));
        sql.executeUpdate(appointment(81002, 81002, 81001, "10:30", "11:00", "CONFIRMED", "other"));
        reject(connection, sql, "23505", appointment(81001, 81001, 81001, "11:00", "11:30", "CONFIRMED", "p1"));
        reject(connection, sql, "23503", appointment(81002, 81002, 81002, "11:00", "12:00", "CONFIRMED", "bad-pair"));
        reject(connection, sql, "23514", appointment(81002, 81001, 81001, "11:00", "11:30", "CANCELLED", "bad-status"));
        reject(connection, sql, "23505", "INSERT INTO users (telegram_id) VALUES (81001)");
        assertEquals(3, count(sql, "SELECT count(*) FROM appointments WHERE client_id IN (81001,81002)"));
        sql.executeUpdate("UPDATE appointments SET status='CANCELLED', cancelled_at='2030-01-15 09:00+03' WHERE client_id=81001 AND request_key='p1'");
        sql.executeUpdate(appointment(81002, 81001, 81001, "10:30", "11:00", "CONFIRMED", "released"));
        assertEquals(4, count(sql, "SELECT count(*) FROM appointments WHERE client_id IN (81001,81002)"));
        assertEquals(3, count(sql, "SELECT count(*) FROM appointments WHERE client_id IN (81001,81002) AND status='CONFIRMED'"));
        System.out.println("CONSTRAINTS overlap=23P01 adjacent=OK other=OK duplicate=23505 pair=23503 status=23514 release=OK");
      } finally {
        connection.rollback();
      }
    }
  }

  private static String appointment(long client, long specialist, long service,
      String start, String end, String status, String key) {
    return """
        INSERT INTO appointments (client_id,specialist_id,service_id,starts_at,ends_at,
                                  status,created_at,request_key)
        VALUES (%d,%d,%d,'2030-01-15 %s+03','2030-01-15 %s+03',
                '%s','2030-01-15 08:00+03','%s')
        """.formatted(client, specialist, service, start, end, status, key);
  }

  private static void reject(Connection connection, Statement sql, String state, String command)
      throws SQLException {
    Savepoint savepoint = connection.setSavepoint();
    SQLException exception = assertThrows(SQLException.class, () -> sql.executeUpdate(command));
    assertEquals(state, exception.getSQLState());
    connection.rollback(savepoint);
    connection.releaseSavepoint(savepoint);
  }

  private static int count(Statement sql, String query) throws SQLException {
    try (var result = sql.executeQuery(query)) {
      result.next();
      return result.getInt(1);
    }
  }
}
