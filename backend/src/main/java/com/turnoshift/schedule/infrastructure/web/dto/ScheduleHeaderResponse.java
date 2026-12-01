package com.turnoshift.schedule.infrastructure.web.dto;

import com.turnoshift.schedule.domain.Schedule;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record ScheduleHeaderResponse(
        UUID id,
        UUID organizationId,
        UUID siteId,
        LocalDate weekStart,
        UUID currentPublicationId,
        long lockVersion,
        Instant createdAt,
        Instant updatedAt
) {
    public static ScheduleHeaderResponse from(Schedule s) {
        if (s == null) {
            return null;
        }
        return new ScheduleHeaderResponse(
                s.id(),
                s.organizationId(),
                s.siteId(),
                s.weekStart(),
                s.currentPublicationId(),
                s.lockVersion(),
                s.createdAt(),
                s.updatedAt()
        );
    }
}
