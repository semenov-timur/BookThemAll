package ru.bookthemall.backend.persistence.postgres;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;

@Embeddable
public record SpecialistServiceId(
    @Column(name = "specialist_id", nullable = false) long specialistId,
    @Column(name = "service_id", nullable = false) long serviceId) implements Serializable {}
