package com.turnoshift.schedule.infrastructure.web.dto;

import java.util.UUID;

public record PlanningTemplateShiftBreakResponse(
        UUID id,
        String breakType,
        int startOffsetMinutes,
        int durationMinutes,
        boolean isComputable,
        boolean reducesCoverage
) {}
