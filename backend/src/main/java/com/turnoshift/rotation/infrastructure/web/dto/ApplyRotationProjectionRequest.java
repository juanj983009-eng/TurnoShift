package com.turnoshift.rotation.infrastructure.web.dto;

import java.time.LocalDate;
import java.util.UUID;

public record ApplyRotationProjectionRequest(
        UUID draftId,
        UUID siteId,
        LocalDate weekStart,
        long expectedDraftLockVersion,
        String previewFingerprintHex
) {}
