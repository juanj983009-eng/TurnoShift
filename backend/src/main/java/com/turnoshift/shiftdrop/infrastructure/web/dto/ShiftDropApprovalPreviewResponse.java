package com.turnoshift.shiftdrop.infrastructure.web.dto;

import com.turnoshift.schedule.infrastructure.web.dto.ValidationBlockingErrorResponse;
import com.turnoshift.schedule.infrastructure.web.dto.ValidationWarningResponse;

import java.util.List;
import java.util.UUID;

public record ShiftDropApprovalPreviewResponse(
        UUID shiftDropId,
        UUID candidateEmployeeId,
        String candidateName,
        boolean isValid,
        String validationFingerprint,
        List<ValidationBlockingErrorResponse> blockingErrors,
        List<ValidationWarningResponse> warnings
) {}
