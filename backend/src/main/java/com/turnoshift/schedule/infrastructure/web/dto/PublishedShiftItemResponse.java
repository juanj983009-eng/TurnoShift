package com.turnoshift.schedule.infrastructure.web.dto;

import com.turnoshift.schedule.domain.PublishedShiftRecord;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record PublishedShiftItemResponse(
        UUID assignmentId,
        UUID assignmentRevisionId,
        UUID employeeId,
        UUID positionId,
        Instant startsAt,
        Instant endsAt,
        String employeeNameSnapshot,
        String positionNameSnapshot,
        List<PlannedBreakDto> plannedBreaks
) {
    public PublishedShiftItemResponse(
            UUID assignmentId,
            UUID assignmentRevisionId,
            UUID employeeId,
            UUID positionId,
            Instant startsAt,
            Instant endsAt,
            String employeeNameSnapshot,
            String positionNameSnapshot
    ) {
        this(assignmentId, assignmentRevisionId, employeeId, positionId, startsAt, endsAt, employeeNameSnapshot, positionNameSnapshot, List.of());
    }

    public static PublishedShiftItemResponse from(PublishedShiftRecord r) {
        List<PlannedBreakDto> breaks = r.plannedBreaks() != null
                ? r.plannedBreaks().stream().map(PlannedBreakDto::from).toList()
                : List.of();
        return new PublishedShiftItemResponse(
                r.assignmentId(),
                r.assignmentRevisionId(),
                r.employeeId(),
                r.positionId(),
                r.interval().startsAt(),
                r.interval().endsAt(),
                r.employeeNameSnapshot(),
                r.positionNameSnapshot(),
                breaks
        );
    }
}
