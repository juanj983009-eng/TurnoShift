package com.turnoshift.shiftdrop.infrastructure.web.dto;

import com.turnoshift.shiftdrop.domain.ShiftDropStatus;

import java.time.Instant;
import java.util.UUID;

public record ShiftDropResponse(
        UUID id,
        UUID scheduleId,
        UUID siteId,
        UUID assignmentId,
        UUID titularEmployeeId,
        String titularEmployeeName,
        UUID positionId,
        String positionName,
        Instant startsAt,
        Instant endsAt,
        int plannedBreaksCount,
        ShiftDropStatus status,
        String reasonNote,
        Instant expiresAt,
        int claimsCount,
        long lockVersion,
        Instant createdAt
) {}
