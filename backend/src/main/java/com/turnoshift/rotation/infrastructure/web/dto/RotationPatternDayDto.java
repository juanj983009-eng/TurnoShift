package com.turnoshift.rotation.infrastructure.web.dto;

import com.turnoshift.rotation.domain.RotationPatternDay;
import com.turnoshift.rotation.domain.RotationPatternDayBreak;

import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

public record RotationPatternDayDto(
        UUID id,
        int dayIndex,
        boolean isWorkDay,
        LocalTime startTime,
        int endDayOffset,
        LocalTime endTime,
        int durationMinutes,
        UUID positionId,
        List<RotationPatternDayBreakDto> breaks
) {
    public static RotationPatternDayDto from(RotationPatternDay d) {
        List<RotationPatternDayBreakDto> breakDtos = d.breaks() != null
                ? d.breaks().stream().map(RotationPatternDayBreakDto::from).toList()
                : List.of();
        return new RotationPatternDayDto(
                d.id(),
                d.dayIndex(),
                d.isWorkDay(),
                d.startTime(),
                d.endDayOffset(),
                d.endTime(),
                d.durationMinutes(),
                d.positionId(),
                breakDtos
        );
    }

    public RotationPatternDay toDomain() {
        UUID dayId = id != null ? id : UUID.randomUUID();
        List<RotationPatternDayBreak> domainBreaks = breaks != null
                ? breaks.stream().map(RotationPatternDayBreakDto::toDomain).toList()
                : List.of();
        return new RotationPatternDay(
                dayId,
                dayIndex,
                isWorkDay,
                startTime,
                endDayOffset,
                endTime,
                durationMinutes,
                positionId,
                domainBreaks
        );
    }
}
