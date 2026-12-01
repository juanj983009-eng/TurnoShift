package com.turnoshift.swap.application;

import com.turnoshift.swap.domain.SwapStatus;

import java.util.List;
import java.util.UUID;

public record SwapApprovalResult(
        UUID id,
        SwapStatus status,
        long version,
        boolean scheduleChanged,
        UUID changeSetId,
        List<PublicationSummary> publications
) {
    public record PublicationSummary(
            UUID id,
            UUID scheduleId,
            int number
    ) {}
}
