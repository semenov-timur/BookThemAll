package ru.bookthemall.backend.persistence.postgres;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface SpecialistJpaRepository extends JpaRepository<SpecialistEntity, Long> {

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT s FROM SpecialistEntity s WHERE s.id = :id")
  Optional<SpecialistEntity> lockById(@Param("id") long id);
}
