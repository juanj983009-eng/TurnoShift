package com.turnoshift.schedule.infrastructure.web.dto;

import com.turnoshift.schedule.application.MyPublishedShiftItem;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record MyPublishedShiftItemResponse(
        UUID assignmentId,
        Instant startsAt,
        Instant endsAt,
        int durationMinutes,
        String positionName,
        UUID siteId,
        String siteName,
        List<PlannedBreakDto> plannedBreaks
) {
    public MyPublishedShiftItemResponse(
            UUID assignmentId,
            Instant startsAt,
            Instant endsAt,
            int durationMinutes,
            String positionName,
            UUID siteId,
            String siteName
    ) {
        this(assignmentId, startsAt, endsAt, durationMinutes, positionName, siteId, siteName, List.of());
    }

    public static MyPublishedShiftItemResponse from(MyPublishedShiftItem item) {
        List<PlannedBreakDto> breaks = item.plannedBreaks() == null
                ? List.of()
                : item.plannedBreaks().stream().map(PlannedBreakDto::from).toList();

        return new MyPublishedShiftItemResponse(
                item.assignmentId(),
                item.startsAt(),
                item.endsAt(),
                item.durationMinutes(),
                item.positionName(),
                item.siteId(),
                item.siteName(),
                breaks
        );
    }
}
