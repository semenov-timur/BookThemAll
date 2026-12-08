package ru.bookthemall.backend.persistence.postgres;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface AppointmentJpaRepository extends JpaRepository<AppointmentEntity, Long> {

  Optional<AppointmentEntity> findByClientIdAndRequestKey(long clientId, String key);

  Optional<AppointmentEntity> findByIdAndClientId(long id, long clientId);

  List<AppointmentEntity> findByClientId(long clientId);

  List<AppointmentEntity> findBySpecialistIdAndStatus(long specialistId, String status);

  List<AppointmentEntity> findBySpecialistIdAndStatusAndStartsAtLessThanAndEndsAtGreaterThan(
      long specialistId, String status, Instant to, Instant from);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query("""
      UPDATE AppointmentEntity a SET a.status = 'CANCELLED', a.cancelledAt = :cancelledAt
      WHERE a.id = :id AND a.clientId = :clientId AND a.status = 'CONFIRMED'
      """)
  int cancelIfConfirmed(@Param("id") long id, @Param("clientId") long clientId,
      @Param("cancelledAt") Instant cancelledAt);
}
