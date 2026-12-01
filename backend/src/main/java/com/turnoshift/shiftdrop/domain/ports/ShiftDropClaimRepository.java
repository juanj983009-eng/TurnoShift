package com.turnoshift.shiftdrop.domain.ports;

import com.turnoshift.shiftdrop.domain.ShiftDropClaim;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Puerto de persistencia para postulaciones de colaboradores a la bolsa de cobertura.
 */
public interface ShiftDropClaimRepository {

    Optional<ShiftDropClaim> findById(UUID organizationId, UUID claimId);

    Optional<ShiftDropClaim> findPendingByEmployeeAndDrop(UUID organizationId, UUID candidateEmployeeId, UUID dropId);

    List<ShiftDropClaim> findByShiftDropId(UUID organizationId, UUID dropId);

    List<ShiftDropClaim> findByCandidateEmployeeId(UUID organizationId, UUID candidateEmployeeId);

    ShiftDropClaim insert(ShiftDropClaim claim);

    ShiftDropClaim updateStatusWithOptimisticLock(ShiftDropClaim claim);

    int discardOtherPendingClaims(
            UUID organizationId,
            UUID dropId,
            UUID winningClaimId,
            String rejectionReason,
            Instant now
    );

    int discardAllPendingClaims(
            UUID organizationId,
            UUID dropId,
            String rejectionReason,
            Instant now
    );
}
