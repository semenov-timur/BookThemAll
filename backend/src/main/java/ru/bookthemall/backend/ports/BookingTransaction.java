package ru.bookthemall.backend.ports;

import java.util.function.Supplier;

/** Граница атомарного прикладного действия; реализация зависит от хранилища. */
public interface BookingTransaction {

  <T> T execute(Supplier<T> action);

  static BookingTransaction direct() {
    return new BookingTransaction() {
      @Override
      public <T> T execute(Supplier<T> action) {
        return action.get();
      }
    };
  }
}
