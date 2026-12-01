package com.turnoshift.schedule.infrastructure.web.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record UpdateDraftAssignmentRequest(
        UUID employeeId,
        UUID positionId,
        Instant startsAt,
        Instant endsAt,
        Long expectedDraftLockVersion,
        List<PlannedBreakDto> plannedBreaks
) {
    public UpdateDraftAssignmentRequest(
            UUID employeeId,
            UUID positionId,
            Instant startsAt,
            Instant endsAt,
            Long expectedDraftLockVersion
    ) {
        this(employeeId, positionId, startsAt, endsAt, expectedDraftLockVersion, List.of());
    }
}
