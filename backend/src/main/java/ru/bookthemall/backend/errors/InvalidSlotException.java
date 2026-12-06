package ru.bookthemall.backend.errors;

public final class InvalidSlotException extends BookingException {

  public InvalidSlotException(String message) {
    super("INVALID_INPUT", message);
  }
}
