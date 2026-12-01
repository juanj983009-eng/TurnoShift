package com.turnoshift.shiftdrop.infrastructure.web.dto;

import com.turnoshift.shiftdrop.domain.ShiftDropClaimStatus;

import java.time.Instant;
import java.util.UUID;

public record ShiftDropClaimResponse(
        UUID id,
        UUID shiftDropId,
        UUID candidateEmployeeId,
        String candidateEmployeeName,
        ShiftDropClaimStatus status,
        String candidateNote,
        String rejectionReason,
        long lockVersion,
        Instant createdAt,
        Instant updatedAt
) {}
