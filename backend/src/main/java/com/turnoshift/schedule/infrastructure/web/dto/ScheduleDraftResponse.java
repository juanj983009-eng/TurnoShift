package com.turnoshift.schedule.infrastructure.web.dto;

import com.turnoshift.schedule.application.ScheduleDraftView;
import com.turnoshift.schedule.domain.DraftStatus;

import java.time.Instant;
import java.util.UUID;

public record ScheduleDraftResponse(
        UUID id,
        UUID organizationId,
        UUID scheduleId,
        UUID basePublicationId,
        DraftStatus status,
        UUID resultPublicationId,
        String changeReason,
        UUID createdByUserId,
        long lockVersion,
        Instant createdAt,
        Instant updatedAt,
        boolean isOutdated,
        int assignmentCount
) {
    public static ScheduleDraftResponse from(ScheduleDraftView v) {
        return new ScheduleDraftResponse(
                v.id(),
                v.organizationId(),
                v.scheduleId(),
                v.basePublicationId(),
                v.status(),
                v.resultPublicationId(),
                v.changeReason(),
                v.createdByUserId(),
                v.lockVersion(),
                v.createdAt(),
                v.updatedAt(),
                v.isOutdated(),
                v.assignments().size()
        );
    }
}
