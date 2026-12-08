package ru.bookthemall.backend.persistence.postgres;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import org.postgresql.util.PSQLException;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import ru.bookthemall.backend.domain.Appointment;
import ru.bookthemall.backend.domain.AppointmentStatus;
import ru.bookthemall.backend.domain.Client;
import ru.bookthemall.backend.domain.ServiceOffering;
import ru.bookthemall.backend.domain.Specialist;
import ru.bookthemall.backend.domain.SpecialistService;
import ru.bookthemall.backend.domain.TimeInterval;
import ru.bookthemall.backend.domain.WorkInterval;
import ru.bookthemall.backend.errors.AppointmentNotFoundException;
import ru.bookthemall.backend.errors.IdempotencyConflictException;
import ru.bookthemall.backend.errors.SlotTakenException;
import ru.bookthemall.backend.ports.AppointmentRepository;
import ru.bookthemall.backend.ports.CatalogRepository;
import ru.bookthemall.backend.ports.WorkIntervalRepository;

/** Адаптер портов к постоянному хранилищу. Границу записи задаёт прикладной сервис. */
@Repository
@Profile("postgres")
public class PostgresBookingRepository
    implements CatalogRepository, WorkIntervalRepository, AppointmentRepository {

  private final ClientJpaRepository clients;
  private final SpecialistJpaRepository specialists;
  private final ServiceJpaRepository services;
  private final SpecialistServiceJpaRepository pairs;
  private final WorkIntervalJpaRepository schedule;
  private final AppointmentJpaRepository appointments;

  public PostgresBookingRepository(ClientJpaRepository clients, SpecialistJpaRepository specialists,
      ServiceJpaRepository services, SpecialistServiceJpaRepository pairs,
      WorkIntervalJpaRepository schedule, AppointmentJpaRepository appointments) {
    this.clients = clients;
    this.specialists = specialists;
    this.services = services;
    this.pairs = pairs;
    this.schedule = schedule;
    this.appointments = appointments;
  }

  @Override
  public Optional<Client> findClient(long clientId) {
    return clients.findById(clientId).map(PostgresBookingRepository::client);
  }

  @Override
  public Optional<Client> findClientByTelegramId(long telegramId) {
    return clients.findByTelegramId(telegramId).map(PostgresBookingRepository::client);
  }

  @Override
  @Transactional
  public Client getOrCreateClient(long telegramId) {
    Optional<Client> existing = findClientByTelegramId(telegramId);
    if (existing.isPresent()) {
      return existing.get();
    }
    clients.insertIfAbsent(telegramId);
    return findClientByTelegramId(telegramId).orElseThrow();
  }

  @Override
  public Optional<Specialist> findSpecialist(long specialistId) {
    return specialists.findById(specialistId).map(PostgresBookingRepository::specialist);
  }

  @Override
  public void lockSpecialistForBooking(long specialistId) {
    specialists.lockById(specialistId);
  }

  @Override
  public Optional<ServiceOffering> findService(long serviceId) {
    return services.findById(serviceId).map(PostgresBookingRepository::service);
  }

  @Override
  public Optional<SpecialistService> findPair(long specialistId, long serviceId) {
    return pairs.findById(new SpecialistServiceId(specialistId, serviceId))
        .map(row -> new SpecialistService(row.id.specialistId(), row.id.serviceId(), row.active));
  }

  @Override
  public List<Specialist> findAllSpecialists() {
    return specialists.findAll().stream().map(PostgresBookingRepository::specialist).toList();
  }

  @Override
  public List<ServiceOffering> findAllServices() {
    return services.findAll().stream().map(PostgresBookingRepository::service).toList();
  }

  @Override
  public List<WorkInterval> findWorkIntervals(long specialistId) {
    return schedule.findBySpecialistId(specialistId).stream()
        .map(PostgresBookingRepository::workInterval).toList();
  }

  @Override
  public List<WorkInterval> findWorkIntervals(long specialistId, Instant from, Instant to) {
    return schedule.findBySpecialistIdAndStartsAtLessThanAndEndsAtGreaterThan(specialistId, to, from)
        .stream().map(PostgresBookingRepository::workInterval).toList();
  }

  @Override
  public Optional<Appointment> findByClientAndRequestKey(long clientId, String requestKey) {
    return appointments.findByClientIdAndRequestKey(clientId, requestKey)
        .map(PostgresBookingRepository::appointment);
  }

  @Override
  public Optional<Appointment> findByIdAndClientId(long appointmentId, long clientId) {
    return appointments.findByIdAndClientId(appointmentId, clientId)
        .map(PostgresBookingRepository::appointment);
  }

  @Override
  public List<Appointment> findByClientId(long clientId) {
    return appointments.findByClientId(clientId).stream()
        .map(PostgresBookingRepository::appointment).toList();
  }

  @Override
  public List<Appointment> findConfirmedBySpecialistId(long specialistId) {
    return appointments.findBySpecialistIdAndStatus(specialistId, AppointmentStatus.CONFIRMED.name())
        .stream().map(PostgresBookingRepository::appointment).toList();
  }

  @Override
  public List<Appointment> findConfirmedBySpecialistIdAndPeriod(long specialistId, Instant from, Instant to) {
    return appointments.findBySpecialistIdAndStatusAndStartsAtLessThanAndEndsAtGreaterThan(
        specialistId, AppointmentStatus.CONFIRMED.name(), to, from)
        .stream().map(PostgresBookingRepository::appointment).toList();
  }

  @Override
  public Appointment addConfirmed(long clientId, long specialistId, long serviceId,
      TimeInterval interval, Instant createdAt, String requestKey) {
    AppointmentEntity row = new AppointmentEntity();
    row.clientId = clientId;
    row.specialistId = specialistId;
    row.serviceId = serviceId;
    row.startsAt = interval.startAt();
    row.endsAt = interval.endAt();
    row.status = AppointmentStatus.CONFIRMED.name();
    row.createdAt = createdAt.truncatedTo(ChronoUnit.MICROS);
    row.requestKey = requestKey;
    try {
      return appointment(appointments.saveAndFlush(row));
    } catch (DataIntegrityViolationException exception) {
      for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
        if (cause instanceof PSQLException postgres && postgres.getServerErrorMessage() != null) {
          String constraint = postgres.getServerErrorMessage().getConstraint();
          if ("23505".equals(postgres.getSQLState()) && "appointments_request_unique".equals(constraint)) {
            throw new IdempotencyConflictException();
          }
          if ("23P01".equals(postgres.getSQLState()) && "appointments_no_overlap".equals(constraint)) {
            throw new SlotTakenException();
          }
        }
      }
      throw exception;
    }
  }

  @Override
  public Appointment saveCancellation(Appointment cancellation) {
    if (cancellation.status() != AppointmentStatus.CANCELLED) {
      throw new IllegalArgumentException("Для отмены требуется статус CANCELLED.");
    }
    appointments.cancelIfConfirmed(cancellation.id(), cancellation.clientId(),
        cancellation.cancelledAt().truncatedTo(ChronoUnit.MICROS));
    return findByIdAndClientId(cancellation.id(), cancellation.clientId())
        .orElseThrow(AppointmentNotFoundException::new);
  }

  private static Client client(ClientEntity row) {
    return new Client(row.id, row.telegramId);
  }

  private static Specialist specialist(SpecialistEntity row) {
    return new Specialist(row.id, row.displayName, row.active);
  }

  private static ServiceOffering service(ServiceEntity row) {
    return new ServiceOffering(row.id, row.name, row.durationMinutes, row.active);
  }

  private static WorkInterval workInterval(WorkIntervalEntity row) {
    return new WorkInterval(row.id, row.specialistId, new TimeInterval(row.startsAt, row.endsAt));
  }

  private static Appointment appointment(AppointmentEntity row) {
    return new Appointment(row.id, row.clientId, row.specialistId, row.serviceId,
        new TimeInterval(row.startsAt, row.endsAt), AppointmentStatus.valueOf(row.status),
        row.createdAt, row.cancelledAt, row.requestKey);
  }
}
