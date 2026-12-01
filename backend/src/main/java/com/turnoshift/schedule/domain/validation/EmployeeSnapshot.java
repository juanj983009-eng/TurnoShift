package com.turnoshift.schedule.domain.validation;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Instantánea del estado de un colaborador utilizada en la evaluación de validaciones.
 */
public record EmployeeSnapshot(
        UUID employeeId,
        String displayName,
        UUID currentPositionId,
        boolean isActive,
        Set<UUID> authorizedSiteIds
) {

    public EmployeeSnapshot {
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(displayName, "displayName no puede ser nulo");
        authorizedSiteIds = authorizedSiteIds == null ? Set.of() : Set.copyOf(authorizedSiteIds);
    }

    public EmployeeSnapshot(UUID employeeId, String displayName, UUID currentPositionId, boolean isActive) {
        this(employeeId, displayName, currentPositionId, isActive, Set.of());
    }
}
