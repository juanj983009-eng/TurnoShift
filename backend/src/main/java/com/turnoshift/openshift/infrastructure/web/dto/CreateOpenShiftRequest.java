package com.turnoshift.openshift.infrastructure.web.dto;

import java.time.Instant;
import java.util.UUID;

public record CreateOpenShiftRequest(
        UUID scheduleId,
        UUID siteId,
        UUID positionId,
        Instant startsAt,
        Instant endsAt,
        String note
) {
}
