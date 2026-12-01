package com.turnoshift.schedule.infrastructure.web.dto;

import com.turnoshift.schedule.domain.validation.ScheduleValidationResult;

import java.util.List;
import java.util.UUID;

public record ScheduleValidationResponse(
        boolean canPublish,
        boolean emptySchedule,
        UUID policyVersionId,
        List<ValidationBlockingErrorResponse> blockingErrors,
        List<ValidationWarningResponse> warnings,
        List<EmployeeWeeklySummaryResponse> employeeSummaries,
        String validationFingerprint
) {
    public static ScheduleValidationResponse from(ScheduleValidationResult r) {
        List<ValidationBlockingErrorResponse> errors = r.blockingErrors().stream()
                .map(ValidationBlockingErrorResponse::from)
                .toList();

        List<ValidationWarningResponse> warnings = r.warnings().stream()
                .map(ValidationWarningResponse::from)
                .toList();

        List<EmployeeWeeklySummaryResponse> summaries = r.employeeSummaries().stream()
                .map(EmployeeWeeklySummaryResponse::from)
                .toList();

        return new ScheduleValidationResponse(
                r.canPublish(),
                r.emptySchedule(),
                r.policyVersionId(),
                errors,
                warnings,
                summaries,
                r.validationFingerprintHex()
        );
    }
}
