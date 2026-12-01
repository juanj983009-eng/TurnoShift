package com.turnoshift.certification.infrastructure.web;

import com.turnoshift.certification.application.PositionRequirementItemView;

import java.time.Instant;
import java.util.UUID;

public record PositionRequirementItemResponse(
        UUID certificationId,
        String certificationCode,
        String certificationName,
        boolean certificationActive,
        Instant assignedAt
) {
    public static PositionRequirementItemResponse from(PositionRequirementItemView view) {
        return new PositionRequirementItemResponse(
                view.certificationId(),
                view.certificationCode(),
                view.certificationName(),
                view.certificationActive(),
                view.assignedAt()
        );
    }
}
