package com.turnoshift.openshift.infrastructure.web.dto;

import com.turnoshift.openshift.domain.OpenShiftClaimStatus;
import com.turnoshift.openshift.domain.OpenShiftStatus;

import java.util.UUID;

public record AdjudicationResultResponse(
        UUID claimId,
        UUID openShiftId,
        UUID employeeId,
        OpenShiftClaimStatus claimStatus,
        OpenShiftStatus shiftStatus,
        long claimVersion,
        long shiftVersion,
        UUID changeSetId,
        UUID publicationId,
        int publicationNumber
) {}
