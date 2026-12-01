package com.turnoshift.rotation.infrastructure.web.dto;

import java.time.LocalDate;
import java.util.UUID;

public record CreateRotationSubscriptionRequest(
        UUID siteId,
        UUID employeeId,
        UUID patternId,
        LocalDate anchorDate,
        int phaseOffsetDays,
        LocalDate validFrom,
        LocalDate validUntil,
        UUID customPositionId
) {}
