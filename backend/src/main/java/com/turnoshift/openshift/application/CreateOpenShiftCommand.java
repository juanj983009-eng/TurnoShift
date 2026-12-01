package com.turnoshift.openshift.application;

import java.time.Instant;
import java.util.UUID;

public record CreateOpenShiftCommand(
        UUID organizationId,
        UUID userId,
        String userRole,
        UUID scheduleId,
        UUID siteId,
        UUID positionId,
        Instant startsAt,
        Instant endsAt,
        String note
) {
}
