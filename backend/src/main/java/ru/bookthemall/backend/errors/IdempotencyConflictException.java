package ru.bookthemall.backend.errors;

public final class IdempotencyConflictException extends BookingException {

  public IdempotencyConflictException() {
    super("IDEMPOTENCY_CONFLICT", "Ключ команды уже использован.");
  }
}
