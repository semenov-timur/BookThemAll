package ru.bookthemall.backend.persistence.postgres;

import org.springframework.data.jpa.repository.JpaRepository;

interface ServiceJpaRepository extends JpaRepository<ServiceEntity, Long> {}
