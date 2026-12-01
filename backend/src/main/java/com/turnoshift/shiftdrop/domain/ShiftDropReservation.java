package com.turnoshift.shiftdrop.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Reserva exclusiva de una asignación publicada en una solicitud de cesión en bolsa.
 * Garantiza que una asignación no participe simultáneamente en más de una cesión o intercambio.
 */
public record ShiftDropReservation(
        UUID organizationId,
        UUID assignmentId,
        UUID shiftDropId,
        Instant createdAt
) {
    public ShiftDropReservation {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(assignmentId, "assignmentId no puede ser nulo");
        Objects.requireNonNull(shiftDropId, "shiftDropId no puede ser nulo");
        Objects.requireNonNull(createdAt, "createdAt no puede ser nulo");
    }
}
