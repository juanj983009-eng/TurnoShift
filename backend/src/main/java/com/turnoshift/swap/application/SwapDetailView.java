package com.turnoshift.swap.application;

import com.turnoshift.swap.domain.SwapAction;
import com.turnoshift.swap.domain.SwapEvent;
import com.turnoshift.swap.domain.SwapStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record SwapDetailView(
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
        SwapShiftItemView sourceShift,
        SwapShiftItemView targetShift,
        List<SwapAction> availableActions,
        List<SwapEvent> events
) {
    public record SwapShiftItemView(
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
