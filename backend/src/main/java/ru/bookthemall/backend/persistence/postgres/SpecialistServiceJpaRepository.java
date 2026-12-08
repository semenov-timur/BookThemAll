package ru.bookthemall.backend.persistence.postgres;

import org.springframework.data.jpa.repository.JpaRepository;

interface SpecialistServiceJpaRepository
    extends JpaRepository<SpecialistServiceEntity, SpecialistServiceId> {}
