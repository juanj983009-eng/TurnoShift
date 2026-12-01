package com.turnoshift.schedule.infrastructure.web.dto;

import com.turnoshift.schedule.domain.DraftAssignment;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record DraftAssignmentItemResponse(
        UUID id,
        UUID assignmentId,
        UUID baseRevisionId,
        UUID employeeId,
        UUID positionId,
        Instant startsAt,
        Instant endsAt,
        Instant createdAt,
        Instant updatedAt,
        List<PlannedBreakDto> plannedBreaks,
        String origin
) {
    public DraftAssignmentItemResponse(
            UUID id,
            UUID assignmentId,
            UUID baseRevisionId,
            UUID employeeId,
            UUID positionId,
            Instant startsAt,
            Instant endsAt,
            Instant createdAt,
            Instant updatedAt,
            List<PlannedBreakDto> plannedBreaks
    ) {
        this(id, assignmentId, baseRevisionId, employeeId, positionId, startsAt, endsAt, createdAt, updatedAt, plannedBreaks, "MANUAL");
    }

    public DraftAssignmentItemResponse(
            UUID id,
            UUID assignmentId,
            UUID baseRevisionId,
            UUID employeeId,
            UUID positionId,
            Instant startsAt,
            Instant endsAt,
            Instant createdAt,
            Instant updatedAt
    ) {
        this(id, assignmentId, baseRevisionId, employeeId, positionId, startsAt, endsAt, createdAt, updatedAt, List.of(), "MANUAL");
    }

    public static DraftAssignmentItemResponse from(DraftAssignment a) {
        List<PlannedBreakDto> breaks = a.plannedBreaks() != null
                ? a.plannedBreaks().stream().map(PlannedBreakDto::from).toList()
                : List.of();
        return new DraftAssignmentItemResponse(
                a.id(),
                a.assignmentId(),
                a.baseRevisionId(),
                a.employeeId(),
                a.positionId(),
                a.interval().startsAt(),
                a.interval().endsAt(),
                a.createdAt(),
                a.updatedAt(),
                breaks,
                a.origin()
        );
    }
}
