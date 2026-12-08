package ru.bookthemall.backend.ports;

import java.util.List;
import java.util.Optional;
import ru.bookthemall.backend.domain.Client;
import ru.bookthemall.backend.domain.ServiceOffering;
import ru.bookthemall.backend.domain.Specialist;
import ru.bookthemall.backend.domain.SpecialistService;

public interface CatalogRepository {

  Optional<Client> findClient(long clientId);

  Optional<Client> findClientByTelegramId(long telegramId);

  /** Атомарно сопоставляет Telegram ID с единственным внутренним клиентом. */
  Client getOrCreateClient(long telegramId);

  Optional<Specialist> findSpecialist(long specialistId);

  /** При постоянном хранении сериализует подтверждения одного специалиста внутри транзакции. */
  default void lockSpecialistForBooking(long specialistId) {}

  Optional<ServiceOffering> findService(long serviceId);

  Optional<SpecialistService> findPair(long specialistId, long serviceId);

  List<Specialist> findAllSpecialists();

  List<ServiceOffering> findAllServices();
}
