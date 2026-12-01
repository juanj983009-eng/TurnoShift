package com.turnoshift.openshift.domain.ports;

import com.turnoshift.openshift.application.OpenShiftClaimView;
import com.turnoshift.openshift.domain.OpenShiftClaim;
import com.turnoshift.openshift.domain.OpenShiftClaimStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OpenShiftClaimRepository {

    void insert(OpenShiftClaim claim);

    void update(OpenShiftClaim claim);

    boolean updateStatusWithOptimisticLock(
            UUID organizationId,
            UUID claimId,
            OpenShiftClaimStatus expectedStatus,
            OpenShiftClaimStatus newStatus,
            String cancellationReason,
            String rejectionReason,
            UUID appliedChangeSetId,
            long expectedLockVersion,
            Instant now
    );

    Optional<OpenShiftClaim> findById(UUID organizationId, UUID claimId);

    Optional<OpenShiftClaimView> findViewById(UUID organizationId, UUID claimId);

    Optional<OpenShiftClaim> findPendingByEmployeeAndShift(UUID organizationId, UUID employeeId, UUID openShiftId);

    boolean hasRejectedClaim(UUID organizationId, UUID employeeId, UUID openShiftId);

    List<OpenShiftClaimView> findClaimsByEmployee(UUID organizationId, UUID employeeId);

    List<OpenShiftClaimView> findClaimsByOpenShift(UUID organizationId, UUID openShiftId);

    int discardOtherPendingClaims(UUID organizationId, UUID openShiftId, UUID winningClaimId, Instant now);
}
