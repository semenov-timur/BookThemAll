package ru.bookthemall.backend.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.List;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.bookthemall.backend.application.AvailabilityService;
import ru.bookthemall.backend.application.AvailabilityService.ServiceView;
import ru.bookthemall.backend.application.AvailabilityService.SpecialistView;
import ru.bookthemall.backend.application.BookingService;
import ru.bookthemall.backend.application.BookingService.CreationResult;
import ru.bookthemall.backend.application.BookingService.Scope;
import ru.bookthemall.backend.errors.InvalidSlotException;
import ru.bookthemall.backend.web.ApiResponses.AppointmentResponse;
import ru.bookthemall.backend.web.ApiResponses.HealthResponse;
import ru.bookthemall.backend.web.ApiResponses.SlotsResponse;

@RestController
@RequestMapping("/api/v1")
public class BookingController {

  private final AvailabilityService availability;
  private final BookingService booking;
  private final ServiceAuthenticationInterceptor authentication;
  private final ApplicationAvailability applicationAvailability;

  public BookingController(
      AvailabilityService availability, BookingService booking,
      ServiceAuthenticationInterceptor authentication,
      ApplicationAvailability applicationAvailability) {
    this.availability = availability;
    this.booking = booking;
    this.authentication = authentication;
    this.applicationAvailability = applicationAvailability;
  }

  @GetMapping("/services")
  public List<ServiceView> services() {
    return availability.listServices();
  }

  @GetMapping("/specialists")
  public List<SpecialistView> specialists(@RequestParam("serviceId") String serviceId) {
    return availability.listSpecialists(positiveId(serviceId));
  }

  @GetMapping("/slots")
  public SlotsResponse slots(
      @RequestParam("specialistId") String specialistId,
      @RequestParam("serviceId") String serviceId,
      @RequestParam("date") String date) {
    if (!date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
      throw new InvalidSlotException("Некорректная дата поиска.");
    }
    return SlotsResponse.from(availability.availableSlots(
        positiveId(specialistId), positiveId(serviceId), LocalDate.parse(date)));
  }

  @PostMapping("/appointments")
  public ResponseEntity<AppointmentResponse> create(
      @RequestAttribute(ServiceAuthenticationInterceptor.CLIENT_ID) long clientId,
      HttpServletRequest httpRequest,
      @Valid @RequestBody CreateAppointmentRequest request) {
    List<String> keys = Collections.list(httpRequest.getHeaders("Idempotency-Key"));
    if (keys.size() != 1) {
      throw new InvalidSlotException("Некорректный ключ подтверждения.");
    }
    CreationResult result = booking.createAppointment(clientId, request.specialistId(),
        request.serviceId(), OffsetDateTime.parse(request.startAt()).toInstant(), keys.get(0));
    return ResponseEntity.status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
        .body(AppointmentResponse.from(result.appointment()));
  }

  @GetMapping("/appointments/me")
  public List<AppointmentResponse> ownAppointments(
      @RequestAttribute(ServiceAuthenticationInterceptor.CLIENT_ID) long clientId,
      @RequestParam(name = "scope", required = false) String scope) {
    Scope selected;
    if (scope == null || scope.equals("future")) {
      selected = Scope.FUTURE;
    } else if (scope.equals("history")) {
      selected = Scope.HISTORY;
    } else {
      throw new InvalidSlotException("Некорректная область просмотра записей.");
    }
    return booking.listAppointments(clientId, selected).stream()
        .map(AppointmentResponse::from).toList();
  }

  @PostMapping("/appointments/{id}/cancel")
  public AppointmentResponse cancel(
      @RequestAttribute(ServiceAuthenticationInterceptor.CLIENT_ID) long clientId,
      @PathVariable("id") String appointmentId) {
    return AppointmentResponse.from(booking.cancelAppointment(clientId, positiveId(appointmentId)));
  }

  @GetMapping("/health")
  public HealthResponse health() {
    if (!authentication.isConfigured()
        || applicationAvailability.getReadinessState() != ReadinessState.ACCEPTING_TRAFFIC) {
      throw new IllegalStateException("Сервис не готов принимать запросы.");
    }
    return new HealthResponse("UP");
  }

  private static long positiveId(String value) {
    if (value.matches("[0-9]+")) {
      try {
        long id = Long.parseLong(value);
        if (id > 0) {
          return id;
        }
      } catch (NumberFormatException exception) {
        // Выход за диапазон long обрабатывается как некорректный ввод.
      }
    }
    throw new InvalidSlotException("Некорректный идентификатор.");
  }
}
