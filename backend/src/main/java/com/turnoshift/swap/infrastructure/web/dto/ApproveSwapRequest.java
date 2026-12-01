package com.turnoshift.swap.infrastructure.web.dto;

import java.util.Set;

public record ApproveSwapRequest(
        Long expectedVersion,
        String validationFingerprint,
        String reason,
        Set<String> acknowledgedWarningFingerprints
) {}
