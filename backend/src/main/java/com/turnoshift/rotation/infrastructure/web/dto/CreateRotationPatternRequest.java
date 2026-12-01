package com.turnoshift.rotation.infrastructure.web.dto;

import java.util.List;
import java.util.UUID;

public record CreateRotationPatternRequest(
        UUID siteId,
        String name,
        String description,
        int cycleLengthDays,
        List<RotationPatternDayDto> days
) {}
