package com.turnoshift.schedule.infrastructure.web.dto;

import java.util.List;
import java.util.UUID;

public record PlanningTemplateShiftResponse(
        UUID id,
        int startDayOffset,
        String startTime,
        int endDayOffset,
        String endTime,
        int durationMinutes,
        UUID employeeId,
        String employeeDisplayName,
        UUID positionId,
        String positionName,
        List<PlanningTemplateShiftBreakResponse> breaks
) {
    public PlanningTemplateShiftResponse(
            UUID id,
            int startDayOffset,
            String startTime,
            int endDayOffset,
            String endTime,
            int durationMinutes,
            UUID employeeId,
            String employeeDisplayName,
            UUID positionId,
            String positionName
    ) {
        this(id, startDayOffset, startTime, endDayOffset, endTime, durationMinutes, employeeId, employeeDisplayName, positionId, positionName, List.of());
    }
}
