package com.turnoshift.swap.infrastructure.web.dto;

import com.turnoshift.schedule.infrastructure.web.dto.ValidationBlockingErrorResponse;
import com.turnoshift.schedule.infrastructure.web.dto.ValidationWarningResponse;

import java.util.List;
import java.util.UUID;

public record SwapApprovalPreviewResponse(
        UUID swapId,
        long version,
        UUID policyVersionId,
        boolean canProceed,
        List<ValidationBlockingErrorResponse> blockers,
        List<ValidationWarningResponse> warnings,
        String validationFingerprint,
        SwapApprovalRequirementsResponse requirements
) {
    public record SwapApprovalRequirementsResponse(
            boolean reasonRequired
    ) {}
}
