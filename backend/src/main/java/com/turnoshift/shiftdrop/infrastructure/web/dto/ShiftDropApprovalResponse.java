package com.turnoshift.shiftdrop.infrastructure.web.dto;

import com.turnoshift.shiftdrop.domain.ShiftDropStatus;

import java.time.Instant;
import java.util.UUID;

public record ShiftDropApprovalResponse(
        UUID shiftDropId,
        ShiftDropStatus status,
        UUID publicationId,
        int publicationNumber,
        UUID newAssignmentRevisionId,
        UUID reassignedEmployeeId,
        String reassignedEmployeeName,
        int preservedBreaksCount,
        Instant resolvedAt
) {}
