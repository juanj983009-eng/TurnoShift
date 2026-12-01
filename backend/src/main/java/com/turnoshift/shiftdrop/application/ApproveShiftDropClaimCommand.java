package com.turnoshift.shiftdrop.application;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Comando para la aprobación atómica de una postulación a la bolsa de cobertura de cesión.
 */
public record ApproveShiftDropClaimCommand(
        UUID organizationId,
        UUID approverUserId,
        String approverRole,
        UUID approverEmployeeId,
        UUID dropId,
        UUID claimId,
        long expectedDropVersion,
        long expectedClaimVersion,
        String validationFingerprint,
        Set<String> acknowledgedWarningFingerprints,
        String reason,
        UUID correlationId
) {
    public ApproveShiftDropClaimCommand {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(approverUserId, "approverUserId no puede ser nulo");
        Objects.requireNonNull(approverRole, "approverRole no puede ser nulo");
        Objects.requireNonNull(dropId, "dropId no puede ser nulo");
        Objects.requireNonNull(claimId, "claimId no puede ser nulo");
        acknowledgedWarningFingerprints = acknowledgedWarningFingerprints == null ? Set.of() : Set.copyOf(acknowledgedWarningFingerprints);
    }
}
