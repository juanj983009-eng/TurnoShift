package com.turnoshift.shiftdrop.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Evento inmutable de trazabilidad y auditoría de transiciones de cesión de turnos.
 * Conforme a V41 y Documento 41 (§5.2, §5.3).
 */
public record ShiftDropEvent(
        UUID id,
        UUID organizationId,
        UUID shiftDropId,
        int sequenceNumber,
        ShiftDropStatus previousStatus,
        ShiftDropStatus newStatus,
        String actorType,
        UUID actorUserId,
        String systemActorCode,
        String reasonCode,
        String reasonNote,
        UUID correlationId,
        Instant occurredAt
) {
    public ShiftDropEvent {
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(shiftDropId, "shiftDropId no puede ser nulo");
        if (sequenceNumber <= 0) {
            throw new IllegalArgumentException("sequenceNumber debe ser mayor que cero (sequenceNumber > 0)");
        }
        Objects.requireNonNull(newStatus, "newStatus no puede ser nulo");
        Objects.requireNonNull(actorType, "actorType no puede ser nulo");
        if (!"USER".equals(actorType) && !"SYSTEM".equals(actorType)) {
            throw new IllegalArgumentException("actorType debe ser 'USER' o 'SYSTEM'");
        }
        if ("USER".equals(actorType) && actorUserId == null) {
            throw new IllegalArgumentException("actorUserId es obligatorio cuando actorType es USER");
        }
        Objects.requireNonNull(correlationId, "correlationId no puede ser nulo");
        Objects.requireNonNull(occurredAt, "occurredAt no puede ser nulo");
    }
}
