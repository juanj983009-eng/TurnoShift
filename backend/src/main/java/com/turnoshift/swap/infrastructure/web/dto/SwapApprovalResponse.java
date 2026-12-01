package com.turnoshift.swap.infrastructure.web.dto;

import com.turnoshift.swap.domain.SwapStatus;

import java.util.List;
import java.util.UUID;

public record SwapApprovalResponse(
        UUID id,
        SwapStatus status,
        long version,
        boolean scheduleChanged,
        UUID changeSetId,
        List<PublicationSummaryResponse> publications
) {
    public record PublicationSummaryResponse(
            UUID id,
            UUID scheduleId,
            int number
    ) {}
}
