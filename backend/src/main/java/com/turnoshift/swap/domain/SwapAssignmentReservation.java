package com.turnoshift.swap.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Reserva exclusiva de una asignación en una solicitud de intercambio pendiente.
 * Garantiza que una asignación publicada no participe simultáneamente en más de un intercambio (RN-037).
 */
public record SwapAssignmentReservation(
        UUID organizationId,
        UUID assignmentId,
        UUID swapRequestId,
        String side, // "SOURCE" o "TARGET"
        Instant createdAt
) {
    public SwapAssignmentReservation {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(assignmentId, "assignmentId no puede ser nulo");
        Objects.requireNonNull(swapRequestId, "swapRequestId no puede ser nulo");
        Objects.requireNonNull(side, "side no puede ser nulo");
        Objects.requireNonNull(createdAt, "createdAt no puede ser nulo");
    }
}
