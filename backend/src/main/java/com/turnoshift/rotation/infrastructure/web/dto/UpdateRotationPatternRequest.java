package com.turnoshift.rotation.infrastructure.web.dto;

import java.util.List;

public record UpdateRotationPatternRequest(
        String name,
        String description,
        int cycleLengthDays,
        Boolean isActive,
        List<RotationPatternDayDto> days
) {}
