package com.turnoshift.schedule.infrastructure.web.dto;

import com.turnoshift.schedule.application.MyWeeklyScheduleView;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record MyWeeklyScheduleResponse(
        LocalDate weekStart,
        LocalDate weekEndExclusive,
        String siteName,
        String timezoneId,
        String scheduleStatus,
        Integer publicationNumber,
        Instant publishedAt,
        int totalPlannedMinutes,
        List<MyPublishedShiftItemResponse> shifts
) {
    public static MyWeeklyScheduleResponse from(MyWeeklyScheduleView v) {
        List<MyPublishedShiftItemResponse> shifts = v.shifts() != null
                ? v.shifts().stream().map(MyPublishedShiftItemResponse::from).toList()
                : List.of();

        return new MyWeeklyScheduleResponse(
                v.weekStart(),
                v.weekEndExclusive(),
                v.siteName(),
                v.timezoneId(),
                v.scheduleStatus() != null ? v.scheduleStatus().name() : null,
                v.publicationNumber(),
                v.publishedAt(),
                v.totalPlannedMinutes(),
                shifts
        );
    }
}
