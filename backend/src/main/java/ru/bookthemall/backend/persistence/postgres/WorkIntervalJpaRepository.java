package ru.bookthemall.backend.persistence.postgres;

import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

interface WorkIntervalJpaRepository extends JpaRepository<WorkIntervalEntity, Long> {

  List<WorkIntervalEntity> findBySpecialistId(long specialistId);

  List<WorkIntervalEntity> findBySpecialistIdAndStartsAtLessThanAndEndsAtGreaterThan(
      long specialistId, Instant to, Instant from);
}
