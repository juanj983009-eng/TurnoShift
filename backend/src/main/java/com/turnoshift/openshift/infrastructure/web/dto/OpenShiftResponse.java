package com.turnoshift.openshift.infrastructure.web.dto;

import com.turnoshift.openshift.application.OpenShiftView;
import com.turnoshift.openshift.domain.OpenShiftStatus;

import java.time.Instant;
import java.util.UUID;

public record OpenShiftResponse(
        UUID id,
        UUID organizationId,
        UUID scheduleId,
        UUID siteId,
        String siteName,
        UUID positionId,
        String positionCode,
        String positionName,
        Instant startsAt,
        Instant endsAt,
        long durationMinutes,
        OpenShiftStatus status,
        String note,
        UUID createdByUserId,
        String createdByUserName,
        long lockVersion,
        Instant createdAt,
        Instant updatedAt
) {
    public static OpenShiftResponse from(OpenShiftView view) {
        return new OpenShiftResponse(
                view.id(),
                view.organizationId(),
                view.scheduleId(),
                view.siteId(),
                view.siteName(),
                view.positionId(),
                view.positionCode(),
                view.positionName(),
                view.startsAt(),
                view.endsAt(),
                view.durationMinutes(),
                view.status(),
                view.note(),
                view.createdByUserId(),
                view.createdByUserName(),
                view.lockVersion(),
                view.createdAt(),
                view.updatedAt()
        );
    }
}
