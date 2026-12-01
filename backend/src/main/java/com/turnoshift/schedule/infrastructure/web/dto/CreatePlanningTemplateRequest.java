package com.turnoshift.schedule.infrastructure.web.dto;

import java.time.LocalDate;
import java.util.UUID;

public record CreatePlanningTemplateRequest(
        UUID siteId,
        String name,
        String description,
        LocalDate sourceWeekStart
) {
    public CreatePlanningTemplateRequest(
            String name,
            String description,
            LocalDate sourceWeekStart
    ) {
        this(null, name, description, sourceWeekStart);
    }
}
