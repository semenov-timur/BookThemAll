package ru.bookthemall.backend.web;

import java.time.format.DateTimeParseException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import ru.bookthemall.backend.errors.BookingException;
import ru.bookthemall.backend.web.ApiResponses.ErrorResponse;
import ru.bookthemall.backend.web.ServiceAuthenticationInterceptor.UnauthenticatedException;

@RestControllerAdvice(assignableTypes = BookingController.class)
public class ApiExceptionHandler {

  @ExceptionHandler(UnauthenticatedException.class)
  public ResponseEntity<ErrorResponse> unauthenticated() {
    return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
        .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
        .body(new ErrorResponse("UNAUTHENTICATED", "Служебная аутентификация не пройдена."));
  }

  @ExceptionHandler(BookingException.class)
  public ResponseEntity<ErrorResponse> bookingFailure(BookingException exception) {
    return switch (exception.code()) {
      case "INVALID_INPUT" ->
          error(HttpStatus.BAD_REQUEST, exception.code(), exception.getMessage());
      case "NOT_FOUND" -> error(HttpStatus.NOT_FOUND, exception.code(), exception.getMessage());
      case "SLOT_TAKEN", "IDEMPOTENCY_CONFLICT" ->
          error(HttpStatus.CONFLICT, exception.code(), exception.getMessage());
      default -> unavailable();
    };
  }

  @ExceptionHandler({
      MethodArgumentNotValidException.class,
      HttpMessageNotReadableException.class,
      HttpMediaTypeNotSupportedException.class,
      MissingRequestHeaderException.class,
      MissingServletRequestParameterException.class,
      DateTimeParseException.class
  })
  public ResponseEntity<ErrorResponse> invalidInput() {
    return error(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "Недопустимые входные данные.");
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<ErrorResponse> unavailable() {
    return error(
        HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE", "Сервис временно недоступен.");
  }

  private static ResponseEntity<ErrorResponse> error(
      HttpStatus status, String code, String message) {
    return ResponseEntity.status(status).body(new ErrorResponse(code, message));
  }
}
