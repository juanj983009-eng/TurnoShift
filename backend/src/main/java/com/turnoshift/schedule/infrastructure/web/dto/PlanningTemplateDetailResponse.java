package com.turnoshift.schedule.infrastructure.web.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record PlanningTemplateDetailResponse(
        UUID id,
        UUID organizationId,
        UUID siteId,
        String name,
        String description,
        UUID sourcePublicationId,
        int shiftCount,
        Instant createdAt,
        Instant updatedAt,
        List<PlanningTemplateShiftResponse> shifts
) {}
