package ru.bookthemall.backend.errors;

/** Прикладной отказ с кодом, общим для проверочных сценариев. */
public abstract class BookingException extends RuntimeException {

  private final String code;

  protected BookingException(String code, String message) {
    super(message);
    this.code = code;
  }

  public final String code() {
    return code;
  }
}
