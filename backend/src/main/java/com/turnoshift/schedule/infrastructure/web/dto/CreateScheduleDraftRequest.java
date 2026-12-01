package com.turnoshift.schedule.infrastructure.web.dto;

import java.time.LocalDate;
import java.util.UUID;

public record CreateScheduleDraftRequest(
        UUID siteId,
        LocalDate weekStart,
        Boolean initializeFromCurrentPublication,
        Boolean copyFromPreviousWeek,
        UUID expectedSourcePublicationId,
        UUID templateId
) {
    public CreateScheduleDraftRequest(
            LocalDate weekStart,
            Boolean initializeFromCurrentPublication,
            Boolean copyFromPreviousWeek,
            UUID expectedSourcePublicationId,
            UUID templateId
    ) {
        this(null, weekStart, initializeFromCurrentPublication, copyFromPreviousWeek, expectedSourcePublicationId, templateId);
    }
    public boolean shouldInitializeFromCurrentPublication() {
        if (templateId != null) {
            return false;
        }
        if (copyFromPreviousWeek != null && copyFromPreviousWeek) {
            return false;
        }
        return initializeFromCurrentPublication == null || initializeFromCurrentPublication;
    }

    public boolean shouldCopyFromPreviousWeek() {
        if (templateId != null) {
            return false;
        }
        return copyFromPreviousWeek != null && copyFromPreviousWeek;
    }
}
