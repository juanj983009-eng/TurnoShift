package com.turnoshift.openshift.application;

import com.turnoshift.openshift.domain.OpenShiftStatus;

import java.time.Instant;
import java.util.UUID;

public record OpenShiftView(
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
}
