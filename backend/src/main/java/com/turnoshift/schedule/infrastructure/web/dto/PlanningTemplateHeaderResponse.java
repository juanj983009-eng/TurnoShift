package com.turnoshift.schedule.infrastructure.web.dto;

import com.turnoshift.schedule.domain.template.PlanningTemplate;

import java.time.Instant;
import java.util.UUID;

public record PlanningTemplateHeaderResponse(
        UUID id,
        UUID organizationId,
        UUID siteId,
        String name,
        String description,
        UUID sourcePublicationId,
        int shiftCount,
        Instant createdAt,
        Instant updatedAt
) {
    public static PlanningTemplateHeaderResponse from(PlanningTemplate t) {
        return new PlanningTemplateHeaderResponse(
                t.id(),
                t.organizationId(),
                t.siteId(),
                t.name(),
                t.description(),
                t.sourcePublicationId(),
                t.shiftCount(),
                t.createdAt(),
                t.updatedAt()
        );
    }
}
