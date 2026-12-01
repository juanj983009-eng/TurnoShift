package com.turnoshift.schedule.application;

import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.DraftStatus;
import com.turnoshift.schedule.domain.ScheduleDraft;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Vista de lectura de un borrador de horario semanal y sus asignaciones.
 */
public record ScheduleDraftView(
        UUID id,
        UUID organizationId,
        UUID scheduleId,
        UUID basePublicationId,
        DraftStatus status,
        UUID resultPublicationId,
        String changeReason,
        UUID createdByUserId,
        long lockVersion,
        Instant createdAt,
        Instant updatedAt,
        List<DraftAssignment> assignments,
        boolean isOutdated
) {
    public ScheduleDraftView {
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(scheduleId, "scheduleId no puede ser nulo");
        Objects.requireNonNull(status, "status no puede ser nulo");
        Objects.requireNonNull(createdByUserId, "createdByUserId no puede ser nulo");
        assignments = assignments == null ? List.of() : List.copyOf(assignments);
    }

    public static ScheduleDraftView from(ScheduleDraft draft, boolean isOutdated) {
        Objects.requireNonNull(draft, "draft no puede ser nulo");
        return new ScheduleDraftView(
                draft.id(),
                draft.organizationId(),
                draft.scheduleId(),
                draft.basePublicationId(),
                draft.status(),
                draft.resultPublicationId(),
                draft.changeReason(),
                draft.createdByUserId(),
                draft.lockVersion(),
                draft.createdAt(),
                draft.updatedAt(),
                draft.assignments(),
                isOutdated
        );
    }
}
