package ru.bookthemall.backend.domain;

public record Client(long id, long telegramId) {

  public Client {
    if (id <= 0 || telegramId <= 0) {
      throw new IllegalArgumentException("Идентификаторы клиента должны быть положительными.");
    }
  }
}
