package com.turnoshift.availability.application;

import com.turnoshift.availability.domain.WeeklyAvailabilityRepository;
import com.turnoshift.availability.domain.WeeklyAvailabilitySlot;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso para consultar la disponibilidad habitual semanal de un colaborador.
 */
public class GetWeeklyAvailabilityUseCase {

    private final WeeklyAvailabilityRepository repository;

    public GetWeeklyAvailabilityUseCase(WeeklyAvailabilityRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
    }

    public List<WeeklyAvailabilitySlot> execute(UUID organizationId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        return repository.findByEmployee(organizationId, employeeId);
    }
}
