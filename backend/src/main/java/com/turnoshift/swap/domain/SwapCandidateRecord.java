package com.turnoshift.swap.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Registro de turno publicado de un compañero elegible para proponer un intercambio.
 */
public record SwapCandidateRecord(
        UUID assignmentId,
        UUID revisionId,
        UUID scheduleId,
        UUID publicationId,
        UUID employeeId,
        String employeeName,
        UUID positionId,
        String positionName,
        Instant startsAt,
        Instant endsAt
) {
    public SwapCandidateRecord {
        Objects.requireNonNull(assignmentId, "assignmentId no puede ser nulo");
        Objects.requireNonNull(revisionId, "revisionId no puede ser nulo");
        Objects.requireNonNull(scheduleId, "scheduleId no puede ser nulo");
        Objects.requireNonNull(publicationId, "publicationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(employeeName, "employeeName no puede ser nulo");
        Objects.requireNonNull(positionId, "positionId no puede ser nulo");
        Objects.requireNonNull(positionName, "positionName no puede ser nulo");
        Objects.requireNonNull(startsAt, "startsAt no puede ser nulo");
        Objects.requireNonNull(endsAt, "endsAt no puede ser nulo");
    }
}
