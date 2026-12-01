package com.turnoshift.swap.application;

import com.turnoshift.schedule.domain.validation.ValidationBlockingError;
import com.turnoshift.schedule.domain.validation.ValidationWarning;

import java.util.List;
import java.util.UUID;

public record SwapApprovalPreviewResult(
        UUID swapId,
        long version,
        UUID policyVersionId,
        boolean canProceed,
        List<ValidationBlockingError> blockers,
        List<ValidationWarning> warnings,
        String validationFingerprint,
        boolean reasonRequired
) {}
