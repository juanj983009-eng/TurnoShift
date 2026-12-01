package com.turnoshift.rotation.infrastructure.web.dto;

import com.turnoshift.rotation.domain.EmployeeRotationSubscription;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record RotationSubscriptionResponse(
        UUID id,
        UUID siteId,
        UUID employeeId,
        UUID patternId,
        LocalDate anchorDate,
        int phaseOffsetDays,
        LocalDate validFrom,
        LocalDate validUntil,
        UUID customPositionId,
        boolean isActive,
        UUID createdByUserId,
        Instant createdAt,
        Instant updatedAt
) {
    public static RotationSubscriptionResponse from(EmployeeRotationSubscription s) {
        return new RotationSubscriptionResponse(
                s.id(),
                s.siteId(),
                s.employeeId(),
                s.patternId(),
                s.anchorDate(),
                s.phaseOffsetDays(),
                s.validFrom(),
                s.validUntil(),
                s.customPositionId(),
                s.isActive(),
                s.createdByUserId(),
                s.createdAt(),
                s.updatedAt()
        );
    }
}
