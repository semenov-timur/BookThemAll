package ru.bookthemall.backend.persistence;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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

/** Хранилище контрольных данных одного независимого запуска. */
public final class InMemoryBookingRepository
    implements CatalogRepository, WorkIntervalRepository, AppointmentRepository {

  private final List<Client> clients;
  private final List<Specialist> specialists;
  private final List<ServiceOffering> services;
  private final List<SpecialistService> pairs;
  private final List<WorkInterval> workIntervals;
  private final Map<Long, Appointment> appointments = new LinkedHashMap<>();
  private long nextAppointmentId = 1;

  public InMemoryBookingRepository(
      List<Client> clients,
      List<Specialist> specialists,
      List<ServiceOffering> services,
      List<SpecialistService> pairs,
      List<WorkInterval> workIntervals,
      List<Appointment> initialAppointments) {
    this.clients = new ArrayList<>(clients);
    Set<Long> clientIds = new HashSet<>();
    Set<Long> telegramIds = new HashSet<>();
    for (Client client : this.clients) {
      if (!clientIds.add(client.id()) || !telegramIds.add(client.telegramId())) {
        throw new IllegalArgumentException("Повторяющийся идентификатор клиента.");
      }
    }
    this.specialists = List.copyOf(specialists);
    this.services = List.copyOf(services);
    this.pairs = List.copyOf(pairs);
    this.workIntervals = List.copyOf(workIntervals);
    for (Appointment appointment : initialAppointments) {
      if (appointments.containsKey(appointment.id())) {
        throw new IllegalArgumentException("Повторяющийся идентификатор записи.");
      }
      checkInsertion(appointment);
      appointments.put(appointment.id(), appointment);
      nextAppointmentId = Math.max(nextAppointmentId, Math.incrementExact(appointment.id()));
    }
  }

  @Override
  public synchronized Optional<Client> findClient(long clientId) {
    return clients.stream().filter(client -> client.id() == clientId).findFirst();
  }

  @Override
  public synchronized Optional<Client> findClientByTelegramId(long telegramId) {
    return clients.stream().filter(client -> client.telegramId() == telegramId).findFirst();
  }

  @Override
  public synchronized Client getOrCreateClient(long telegramId) {
    return findClientByTelegramId(telegramId).orElseGet(() -> {
      long id = Math.incrementExact(clients.stream().mapToLong(Client::id).max().orElse(0));
      Client client = new Client(id, telegramId);
      clients.add(client);
      return client;
    });
  }

  @Override
  public Optional<Specialist> findSpecialist(long specialistId) {
    return specialists.stream().filter(specialist -> specialist.id() == specialistId).findFirst();
  }

  @Override
  public Optional<ServiceOffering> findService(long serviceId) {
    return services.stream().filter(service -> service.id() == serviceId).findFirst();
  }

  @Override
  public Optional<SpecialistService> findPair(long specialistId, long serviceId) {
    return pairs.stream()
        .filter(pair -> pair.specialistId() == specialistId && pair.serviceId() == serviceId)
        .findFirst();
  }

  @Override
  public List<Specialist> findAllSpecialists() {
    return specialists;
  }

  @Override
  public List<ServiceOffering> findAllServices() {
    return services;
  }

  @Override
  public List<WorkInterval> findWorkIntervals(long specialistId) {
    return workIntervals.stream()
        .filter(work -> work.specialistId() == specialistId)
        .toList();
  }

  @Override
  public synchronized Optional<Appointment> findByClientAndRequestKey(
      long clientId, String requestKey) {
    return appointments.values().stream()
        .filter(appointment -> appointment.clientId() == clientId
            && appointment.requestKey().equals(requestKey))
        .findFirst();
  }

  @Override
  public synchronized Optional<Appointment> findByIdAndClientId(
      long appointmentId, long clientId) {
    return Optional.ofNullable(appointments.get(appointmentId))
        .filter(appointment -> appointment.clientId() == clientId);
  }

  @Override
  public synchronized List<Appointment> findByClientId(long clientId) {
    return appointments.values().stream()
        .filter(appointment -> appointment.clientId() == clientId)
        .toList();
  }

  @Override
  public synchronized List<Appointment> findConfirmedBySpecialistId(long specialistId) {
    return appointments.values().stream()
        .filter(appointment ->
            appointment.specialistId() == specialistId && appointment.isConfirmed())
        .toList();
  }

  @Override
  public synchronized Appointment addConfirmed(
      long clientId, long specialistId, long serviceId,
      TimeInterval interval, Instant createdAt, String requestKey) {
    Appointment appointment = Appointment.confirmed(
        nextAppointmentId, clientId, specialistId, serviceId, interval, createdAt, requestKey);
    checkInsertion(appointment);
    long followingId = Math.incrementExact(nextAppointmentId);
    appointments.put(appointment.id(), appointment);
    nextAppointmentId = followingId;
    return appointment;
  }

  @Override
  public synchronized Appointment saveCancellation(Appointment cancellation) {
    if (cancellation.status() != AppointmentStatus.CANCELLED) {
      throw new IllegalArgumentException("Для сохранения отмены требуется статус CANCELLED.");
    }
    Appointment current = findByIdAndClientId(cancellation.id(), cancellation.clientId())
        .orElseThrow(AppointmentNotFoundException::new);
    Appointment updated = current.cancel(cancellation.cancelledAt());
    appointments.put(updated.id(), updated);
    return updated;
  }

  private void checkInsertion(Appointment appointment) {
    if (findClient(appointment.clientId()).isEmpty()
        || findSpecialist(appointment.specialistId()).isEmpty()
        || findService(appointment.serviceId()).isEmpty()
        || findPair(appointment.specialistId(), appointment.serviceId()).isEmpty()) {
      throw new IllegalArgumentException("Запись ссылается на отсутствующие данные.");
    }
    if (findByClientAndRequestKey(appointment.clientId(), appointment.requestKey()).isPresent()) {
      throw new IdempotencyConflictException();
    }
    if (appointments.values().stream().anyMatch(appointment::conflictsWith)) {
      throw new SlotTakenException();
    }
  }
}
