package com.turnoshift.openshift.infrastructure.web.dto;

import com.turnoshift.schedule.infrastructure.web.dto.ValidationBlockingErrorResponse;
import com.turnoshift.schedule.infrastructure.web.dto.ValidationWarningResponse;

import java.util.List;
import java.util.UUID;

public record AdjudicationPreviewResponse(
        UUID claimId,
        UUID openShiftId,
        UUID employeeId,
        long version,
        UUID policyVersionId,
        boolean canProceed,
        List<ValidationBlockingErrorResponse> blockers,
        List<ValidationWarningResponse> warnings,
        String validationFingerprint,
        AdjudicationRequirementsResponse requirements
) {
    public record AdjudicationRequirementsResponse(
            boolean reasonRequired
    ) {}
}
