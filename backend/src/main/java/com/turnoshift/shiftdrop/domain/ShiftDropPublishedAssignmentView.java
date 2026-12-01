package com.turnoshift.shiftdrop.domain;

import com.turnoshift.schedule.domain.PlannedBreak;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Vista del turno publicado vigente asociado a una asignación para operaciones de cesión.
 */
public record ShiftDropPublishedAssignmentView(
        UUID organizationId,
        UUID scheduleId,
        UUID siteId,
        UUID assignmentId,
        UUID publicationId,
        UUID revisionId,
        UUID titularEmployeeId,
        UUID positionId,
        Instant startsAt,
        Instant endsAt,
        String employeeNameSnapshot,
        String positionNameSnapshot,
        List<PlannedBreak> plannedBreaks
) {
    public ShiftDropPublishedAssignmentView {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(scheduleId, "scheduleId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(assignmentId, "assignmentId no puede ser nulo");
        Objects.requireNonNull(publicationId, "publicationId no puede ser nulo");
        Objects.requireNonNull(revisionId, "revisionId no puede ser nulo");
        Objects.requireNonNull(titularEmployeeId, "titularEmployeeId no puede ser nulo");
        Objects.requireNonNull(positionId, "positionId no puede ser nulo");
        Objects.requireNonNull(startsAt, "startsAt no puede ser nulo");
        Objects.requireNonNull(endsAt, "endsAt no puede ser nulo");
        plannedBreaks = plannedBreaks == null ? List.of() : List.copyOf(plannedBreaks);
    }
}
