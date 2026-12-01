package com.turnoshift.swap.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Evento inmutable de trazabilidad y auditoría de transiciones de intercambio.
 * Conforme a Documento 07 (§8.3).
 */
public record SwapEvent(
        UUID id,
        UUID organizationId,
        UUID swapRequestId,
        int sequenceNumber,
        SwapStatus previousStatus,
        SwapStatus newStatus,
        String actorType,
        UUID actorUserId,
        String systemActorCode,
        String reasonCode,
        String reasonNote,
        UUID correlationId,
        Instant occurredAt
) {
    public SwapEvent {
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(swapRequestId, "swapRequestId no puede ser nulo");
        Objects.requireNonNull(newStatus, "newStatus no puede ser nulo");
        Objects.requireNonNull(actorType, "actorType no puede ser nulo");
        Objects.requireNonNull(correlationId, "correlationId no puede ser nulo");
        Objects.requireNonNull(occurredAt, "occurredAt no puede ser nulo");
    }
}
