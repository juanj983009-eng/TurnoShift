package com.turnoshift.vacation.infrastructure.web.dto;

import java.util.List;

/**
 * Payload de error RFC 9457 para PUBLISHED_ASSIGNMENT_CONFLICT al aprobar vacaciones.
 */
public record PublishedConflictProblemDetailDto(
        String type,
        String title,
        int status,
        String detail,
        String instance,
        String code,
        String requestId,
        List<ConflictingShiftDto> conflictingShifts,
        boolean hasExternalConflicts
) {
    public PublishedConflictProblemDetailDto {
        conflictingShifts = conflictingShifts != null ? List.copyOf(conflictingShifts) : List.of();
    }
}
