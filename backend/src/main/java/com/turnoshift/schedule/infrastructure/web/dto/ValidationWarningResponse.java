package com.turnoshift.schedule.infrastructure.web.dto;

import com.turnoshift.schedule.domain.validation.ValidationWarning;

import java.util.UUID;

public record ValidationWarningResponse(
        UUID employeeId,
        String employeeName,
        String code,
        int plannedMinutes,
        int thresholdMinutes,
        int excessMinutes,
        String warningFingerprint
) {
    public static ValidationWarningResponse from(ValidationWarning w) {
        return new ValidationWarningResponse(
                w.employeeId(),
                w.employeeName(),
                w.code() != null ? w.code().name() : null,
                w.plannedMinutes(),
                w.thresholdMinutes(),
                w.excessMinutes(),
                w.warningFingerprintHex()
        );
    }
}
