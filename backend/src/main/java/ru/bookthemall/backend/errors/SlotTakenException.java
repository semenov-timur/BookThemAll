package ru.bookthemall.backend.errors;

public final class SlotTakenException extends BookingException {

  public SlotTakenException() {
    super("SLOT_TAKEN", "Выбранное время уже занято.");
  }
}
