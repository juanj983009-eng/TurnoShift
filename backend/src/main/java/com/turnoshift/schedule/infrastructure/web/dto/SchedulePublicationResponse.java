package com.turnoshift.schedule.infrastructure.web.dto;

import com.turnoshift.schedule.domain.SchedulePublication;

import java.time.Instant;
import java.util.UUID;

public record SchedulePublicationResponse(
        UUID id,
        UUID organizationId,
        UUID scheduleId,
        int publicationNumber,
        UUID previousPublicationId,
        UUID policyVersionId,
        String timezoneId,
        String origin,
        UUID changeSetId,
        Instant publishedAt,
        int assignmentCount
) {
    public static SchedulePublicationResponse from(SchedulePublication p) {
        if (p == null) {
            return null;
        }
        return new SchedulePublicationResponse(
                p.id(),
                p.organizationId(),
                p.scheduleId(),
                p.publicationNumber(),
                p.previousPublicationId(),
                p.policyVersionId(),
                p.timezoneIdSnapshot() != null ? p.timezoneIdSnapshot().getId() : null,
                p.origin() != null ? p.origin().name() : null,
                p.changeSetId(),
                p.publishedAt(),
                p.assignments() != null ? p.assignments().size() : 0
        );
    }
}
