package com.turnoshift.swap.infrastructure.web.dto;

import com.turnoshift.swap.domain.SwapAction;
import com.turnoshift.swap.domain.SwapEvent;
import com.turnoshift.swap.domain.SwapStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record SwapDetailResponse(
        UUID id,
        SwapStatus status,
        long version,
        Instant expiresAt,
        Instant resolvedAt,
        String resolutionCode,
        String resolutionNote,
        UUID requesterUserId,
        String requesterName,
        UUID recipientUserId,
        String recipientName,
        SwapShiftItemResponse sourceShift,
        SwapShiftItemResponse targetShift,
        List<SwapAction> availableActions,
        List<SwapEvent> events
) {
    public record SwapShiftItemResponse(
            UUID assignmentId,
            UUID revisionId,
            UUID scheduleId,
            UUID employeeId,
            String employeeName,
            UUID positionId,
            String positionName,
            Instant startsAt,
            Instant endsAt
    ) {}
}
