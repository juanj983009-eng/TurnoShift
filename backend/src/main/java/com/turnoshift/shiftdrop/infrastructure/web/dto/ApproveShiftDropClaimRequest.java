package com.turnoshift.shiftdrop.infrastructure.web.dto;

import java.util.Set;
import java.util.UUID;

public record ApproveShiftDropClaimRequest(
        UUID claimId,
        Long expectedDropVersion,
        Long expectedClaimVersion,
        String validationFingerprint,
        Set<String> acknowledgedWarningFingerprints,
        String reason
) {}
