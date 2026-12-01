package com.turnoshift.absence.infrastructure.web.dto;

import com.turnoshift.absence.domain.AbsenceRequest;
import com.turnoshift.absence.domain.AbsenceRequestStatus;
import com.turnoshift.vacation.infrastructure.web.dto.VacationBreakdownDto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record AbsenceRequestResponse(
        UUID id,
        UUID organizationId,
        UUID employeeId,
        String employeeCode,
        String employeeDisplayName,
        Instant startsAt,
        Instant endsAt,
        String reasonCode,
        String explanation,
        AbsenceRequestStatus status,
        UUID unavailabilityId,
        UUID reviewedByUserId,
        Instant reviewedAt,
        String reviewComment,
        Instant cancelledAt,
        UUID createdByUserId,
        Instant createdAt,
        Instant updatedAt,
        long lockVersion,
        List<VacationBreakdownDto> vacationBreakdown
) {
    public AbsenceRequestResponse {
        vacationBreakdown = vacationBreakdown == null ? List.of() : List.copyOf(vacationBreakdown);
    }

    public static AbsenceRequestResponse from(
            AbsenceRequest r,
            String employeeCode,
            String employeeDisplayName,
            List<VacationBreakdownDto> vacationBreakdown
    ) {
        return new AbsenceRequestResponse(
                r.getId(),
                r.getOrganizationId(),
                r.getEmployeeId(),
                employeeCode,
                employeeDisplayName,
                r.getStartsAt(),
                r.getEndsAt(),
                r.getReasonCode(),
                r.getExplanation(),
                r.getStatus(),
                r.getUnavailabilityId(),
                r.getReviewedByUserId(),
                r.getReviewedAt(),
                r.getReviewComment(),
                r.getCancelledAt(),
                r.getCreatedByUserId(),
                r.getCreatedAt(),
                r.getUpdatedAt(),
                r.getLockVersion(),
                vacationBreakdown
        );
    }

    public static AbsenceRequestResponse from(AbsenceRequest r, String employeeCode, String employeeDisplayName) {
        return from(r, employeeCode, employeeDisplayName, List.of());
    }

    public static AbsenceRequestResponse from(AbsenceRequest r) {
        return from(r, null, null, List.of());
    }
}
