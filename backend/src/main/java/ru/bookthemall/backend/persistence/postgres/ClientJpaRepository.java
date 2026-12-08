package ru.bookthemall.backend.persistence.postgres;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface ClientJpaRepository extends JpaRepository<ClientEntity, Long> {

  Optional<ClientEntity> findByTelegramId(long telegramId);

  @Modifying
  @Query(value = """
      INSERT INTO users (telegram_id) VALUES (:telegramId)
      ON CONFLICT (telegram_id) DO NOTHING
      """, nativeQuery = true)
  int insertIfAbsent(@Param("telegramId") long telegramId);
}
