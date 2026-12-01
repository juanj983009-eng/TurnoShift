package com.turnoshift.rotation.infrastructure.web.dto;

import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.infrastructure.web.dto.PlannedBreakDto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record RotationProjectedShiftDto(
        UUID employeeId,
        UUID positionId,
        Instant startsAt,
        Instant endsAt,
        int durationMinutes,
        List<PlannedBreakDto> plannedBreaks
) {
    public static RotationProjectedShiftDto from(DraftAssignment a) {
        List<PlannedBreakDto> breakDtos = a.plannedBreaks() != null
                ? a.plannedBreaks().stream().map(PlannedBreakDto::from).toList()
                : List.of();
        return new RotationProjectedShiftDto(
                a.employeeId(),
                a.positionId(),
                a.startsAt(),
                a.endsAt(),
                a.durationMinutes(),
                breakDtos
        );
    }
}
