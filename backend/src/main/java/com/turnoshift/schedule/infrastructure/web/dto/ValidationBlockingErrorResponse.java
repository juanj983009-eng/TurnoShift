package com.turnoshift.schedule.infrastructure.web.dto;

import com.turnoshift.schedule.domain.validation.ValidationBlockingError;

import java.util.Map;
import java.util.UUID;

public record ValidationBlockingErrorResponse(
        UUID employeeId,
        String code,
        String message,
        Map<String, Object> details
) {
    public static ValidationBlockingErrorResponse from(ValidationBlockingError e) {
        return new ValidationBlockingErrorResponse(
                e.employeeId(),
                e.code() != null ? e.code().name() : null,
                e.message(),
                e.details()
        );
    }
}
