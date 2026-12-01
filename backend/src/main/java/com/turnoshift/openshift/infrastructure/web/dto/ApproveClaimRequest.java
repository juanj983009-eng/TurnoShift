package com.turnoshift.openshift.infrastructure.web.dto;

import java.util.Set;

public record ApproveClaimRequest(
        Long expectedVersion,
        String validationFingerprint,
        String reason,
        Set<String> acknowledgedWarningFingerprints
) {
    public ApproveClaimRequest {
        acknowledgedWarningFingerprints = acknowledgedWarningFingerprints == null ? Set.of() : Set.copyOf(acknowledgedWarningFingerprints);
    }
}
