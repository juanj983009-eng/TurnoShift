package com.turnoshift.rotation.infrastructure.web.dto;

import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.infrastructure.web.dto.PlannedBreakDto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record RotationPreservedShiftDto(
        UUID id,
        UUID assignmentId,
        UUID employeeId,
        UUID positionId,
        Instant startsAt,
        Instant endsAt,
        int durationMinutes,
        String origin,
        List<PlannedBreakDto> plannedBreaks
) {
    public static RotationPreservedShiftDto from(DraftAssignment a) {
        List<PlannedBreakDto> breakDtos = a.plannedBreaks() != null
                ? a.plannedBreaks().stream().map(PlannedBreakDto::from).toList()
                : List.of();
        return new RotationPreservedShiftDto(
                a.id(),
                a.assignmentId(),
                a.employeeId(),
                a.positionId(),
                a.startsAt(),
                a.endsAt(),
                a.durationMinutes(),
                a.origin(),
                breakDtos
        );
    }
}
