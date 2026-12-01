package com.turnoshift.swap.infrastructure.web.dto;

import java.time.Instant;
import java.util.UUID;

public record SwapCandidateResponse(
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
) {}
