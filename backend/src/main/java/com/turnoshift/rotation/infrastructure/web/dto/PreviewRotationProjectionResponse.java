package com.turnoshift.rotation.infrastructure.web.dto;

import com.turnoshift.schedule.infrastructure.web.dto.ValidationBlockingErrorResponse;
import com.turnoshift.schedule.infrastructure.web.dto.ValidationWarningResponse;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record PreviewRotationProjectionResponse(
        UUID draftId,
        UUID siteId,
        LocalDate weekStart,
        long draftLockVersion,
        String previewFingerprintHex,
        int preservedCount,
        int projectedCount,
        List<RotationProjectedShiftDto> proposedShifts,
        List<RotationPreservedShiftDto> preservedShifts,
        List<ValidationWarningResponse> warnings,
        List<ValidationBlockingErrorResponse> blockingErrors,
        boolean canApply
) {}
