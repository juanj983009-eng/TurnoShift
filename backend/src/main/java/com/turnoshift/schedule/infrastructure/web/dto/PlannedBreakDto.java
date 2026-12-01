package com.turnoshift.schedule.infrastructure.web.dto;

import com.turnoshift.schedule.domain.PlannedBreak;

import java.time.Instant;
import java.util.UUID;

public record PlannedBreakDto(
        UUID id,
        String breakType,
        Instant breakStart,
        Instant breakEnd,
        Boolean isComputable,
        Boolean reducesCoverage
) {
    public static PlannedBreakDto from(PlannedBreak b) {
        return new PlannedBreakDto(
                b.id(),
                b.breakType(),
                b.breakStart(),
                b.breakEnd(),
                b.isComputable(),
                b.reducesCoverage()
        );
    }

    public PlannedBreak toDomain() {
        return new PlannedBreak(
                id != null ? id : UUID.randomUUID(),
                breakType,
                breakStart,
                breakEnd,
                Boolean.TRUE.equals(isComputable),
                reducesCoverage == null || reducesCoverage
        );
    }
}
