package ru.bookthemall.backend.web;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

/** Тело команды подтверждения согласно OpenAPI. */
public record CreateAppointmentRequest(
    @NotNull @Positive Long serviceId,
    @NotNull @Positive Long specialistId,
    @NotNull
    @Pattern(regexp = "[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}"
        + "(\\.[0-9]{1,9})?(Z|[+-]((0[0-9]|1[0-7]):[0-5][0-9]|18:00))")
    String startAt) {}
