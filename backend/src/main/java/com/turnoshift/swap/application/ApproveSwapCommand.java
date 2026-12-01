package com.turnoshift.swap.application;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public record ApproveSwapCommand(
        UUID organizationId,
        UUID approverUserId,
        String approverRole,
        UUID swapId,
        long expectedVersion,
        String validationFingerprint,
        String reason,
        Set<String> acknowledgedWarningFingerprints,
        UUID correlationId
) {
    public ApproveSwapCommand {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(approverUserId, "approverUserId no puede ser nulo");
        Objects.requireNonNull(approverRole, "approverRole no puede ser nulo");
        Objects.requireNonNull(swapId, "swapId no puede ser nulo");
        acknowledgedWarningFingerprints = acknowledgedWarningFingerprints == null ? Set.of() : acknowledgedWarningFingerprints;
    }
}
