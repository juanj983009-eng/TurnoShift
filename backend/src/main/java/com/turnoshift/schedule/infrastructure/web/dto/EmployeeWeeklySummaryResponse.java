package com.turnoshift.schedule.infrastructure.web.dto;

import com.turnoshift.schedule.domain.validation.EmployeeWeeklySummary;

import java.util.UUID;

public record EmployeeWeeklySummaryResponse(
        UUID employeeId,
        String employeeName,
        int plannedMinutes,
        int thresholdMinutes,
        boolean exceeded,
        int grossPlannedMinutes,
        int nonComputableBreakMinutes,
        int netPlannedMinutes
) {
    public EmployeeWeeklySummaryResponse(
            UUID employeeId,
            String employeeName,
            int plannedMinutes,
            int thresholdMinutes,
            boolean exceeded
    ) {
        this(employeeId, employeeName, plannedMinutes, thresholdMinutes, exceeded, plannedMinutes, 0, plannedMinutes);
    }

    public static EmployeeWeeklySummaryResponse from(EmployeeWeeklySummary s) {
        return new EmployeeWeeklySummaryResponse(
                s.employeeId(),
                s.employeeName(),
                s.plannedMinutes(),
                s.thresholdMinutes(),
                s.exceeded(),
                s.grossPlannedMinutes(),
                s.nonComputableBreakMinutes(),
                s.netPlannedMinutes()
        );
    }
}
