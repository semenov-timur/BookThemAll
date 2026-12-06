package ru.bookthemall.backend.errors;

public final class AppointmentNotFoundException extends BookingException {

  public AppointmentNotFoundException() {
    super("NOT_FOUND", "Запись не найдена.");
  }
}
