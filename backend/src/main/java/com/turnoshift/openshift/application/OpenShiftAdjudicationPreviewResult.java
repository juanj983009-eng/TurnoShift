package com.turnoshift.openshift.application;

import com.turnoshift.schedule.domain.validation.ValidationBlockingError;
import com.turnoshift.schedule.domain.validation.ValidationWarning;

import java.util.List;
import java.util.UUID;

public record OpenShiftAdjudicationPreviewResult(
        UUID claimId,
        UUID openShiftId,
        UUID employeeId,
        long version,
        UUID policyVersionId,
        boolean canProceed,
        List<ValidationBlockingError> blockers,
        List<ValidationWarning> warnings,
        String validationFingerprint,
        boolean reasonRequired
) {}
