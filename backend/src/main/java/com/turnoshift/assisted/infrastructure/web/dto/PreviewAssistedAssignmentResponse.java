package com.turnoshift.assisted.infrastructure.web.dto;

import com.turnoshift.assisted.domain.AssistedAssignmentReport;
import com.turnoshift.schedule.infrastructure.web.dto.DraftAssignmentItemResponse;
import com.turnoshift.schedule.infrastructure.web.dto.ValidationBlockingErrorResponse;
import com.turnoshift.schedule.infrastructure.web.dto.ValidationWarningResponse;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record PreviewAssistedAssignmentResponse(
        UUID draftId,
        UUID siteId,
        LocalDate weekStart,
        long draftLockVersion,
        String previewFingerprintHex,
        int preservedExistingCount,
        int newlyAssignedCount,
        List<DraftAssignmentItemResponse> proposedAssignments,
        AssistedAssignmentReport report,
        List<ValidationWarningResponse> warnings,
        List<ValidationBlockingErrorResponse> blockingErrors,
        boolean canApply
) {}
