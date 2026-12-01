package com.turnoshift.assisted.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Colaborador asignado por el motor asistido o previamente presente en el borrador
 * para cubrir una plaza dentro de un tramo de dotación.
 */
public record AssignedEmployeeSlot(
        UUID employeeId,
        String displayName,
        Instant shiftStartsAt,
        Instant shiftEndsAt,
        boolean preferenceMatched
) {
    public AssignedEmployeeSlot {
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(displayName, "displayName no puede ser nulo");
        Objects.requireNonNull(shiftStartsAt, "shiftStartsAt no puede ser nulo");
        Objects.requireNonNull(shiftEndsAt, "shiftEndsAt no puede ser nulo");
        if (!shiftStartsAt.isBefore(shiftEndsAt)) {
            throw new IllegalArgumentException("shiftStartsAt debe ser estrictamente anterior a shiftEndsAt");
        }
    }
}
