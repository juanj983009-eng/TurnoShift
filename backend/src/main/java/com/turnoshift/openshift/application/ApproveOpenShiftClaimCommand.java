package com.turnoshift.openshift.application;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public record ApproveOpenShiftClaimCommand(
        UUID organizationId,
        UUID approverUserId,
        String approverRole,
        UUID claimId,
        long expectedVersion,
        String validationFingerprint,
        String reason,
        Set<String> acknowledgedWarningFingerprints,
        UUID correlationId
) {
    public ApproveOpenShiftClaimCommand {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(approverUserId, "approverUserId no puede ser nulo");
        Objects.requireNonNull(approverRole, "approverRole no puede ser nulo");
        Objects.requireNonNull(claimId, "claimId no puede ser nulo");
        acknowledgedWarningFingerprints = acknowledgedWarningFingerprints == null ? Set.of() : Set.copyOf(acknowledgedWarningFingerprints);
    }
}
