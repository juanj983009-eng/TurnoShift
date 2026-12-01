package com.turnoshift.schedule.infrastructure.web.dto;

import com.turnoshift.schedule.domain.coverage.CoverageSegment;
import com.turnoshift.schedule.domain.coverage.CoverageStatus;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

/**
 * Tramo temporal continuo evaluado para la cobertura de un puesto.
 */
public record CoverageSegmentResponse(
        Instant startsAt,
        Instant endsAt,
        String localStartTime,
        String localEndTime,
        int requiredCount,
        int plannedCount,
        int deficit,
        CoverageStatus status,
        List<UUID> employeeIds,
        List<String> employeeNames
) {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");

    public static CoverageSegmentResponse from(CoverageSegment seg) {
        return new CoverageSegmentResponse(
                seg.startsAt(),
                seg.endsAt(),
                seg.localStartTime().format(TIME_FMT),
                seg.localEndTime().format(TIME_FMT),
                seg.requiredCount(),
                seg.plannedCount(),
                seg.deficit(),
                seg.status(),
                seg.employeeIds(),
                seg.employeeNames()
        );
    }
}
