package com.turnoshift.schedule.application;

import com.turnoshift.schedule.domain.PlannedBreak;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Representación inmutable de un turno personal publicado para un colaborador.
 */
public record MyPublishedShiftItem(
        UUID assignmentId,
        Instant startsAt,
        Instant endsAt,
        int durationMinutes,
        String positionName,
        String currentPositionName,
        UUID siteId,
        String siteName,
        List<PlannedBreak> plannedBreaks
) {
    public MyPublishedShiftItem(
            UUID assignmentId,
            Instant startsAt,
            Instant endsAt,
            int durationMinutes,
            String positionName
    ) {
        this(assignmentId, startsAt, endsAt, durationMinutes, positionName, null, null, null, List.of());
    }

    public MyPublishedShiftItem(
            UUID assignmentId,
            Instant startsAt,
            Instant endsAt,
            int durationMinutes,
            String positionName,
            UUID siteId,
            String siteName
    ) {
        this(assignmentId, startsAt, endsAt, durationMinutes, positionName, null, siteId, siteName, List.of());
    }

    public MyPublishedShiftItem(
            UUID assignmentId,
            Instant startsAt,
            Instant endsAt,
            int durationMinutes,
            String positionName,
            UUID siteId,
            String siteName,
            List<PlannedBreak> plannedBreaks
    ) {
        this(assignmentId, startsAt, endsAt, durationMinutes, positionName, null, siteId, siteName, plannedBreaks);
    }

    public MyPublishedShiftItem {
        Objects.requireNonNull(assignmentId, "assignmentId no puede ser nulo");
        Objects.requireNonNull(startsAt, "startsAt no puede ser nulo");
        Objects.requireNonNull(endsAt, "endsAt no puede ser nulo");
        Objects.requireNonNull(positionName, "positionName no puede ser nulo");
        if (durationMinutes <= 0) {
            throw new IllegalArgumentException("durationMinutes debe ser estrictamente positivo");
        }
        plannedBreaks = (plannedBreaks == null) ? List.of() : List.copyOf(plannedBreaks);
    }
}
