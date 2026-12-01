package com.turnoshift.rotation.infrastructure.web.dto;

import com.turnoshift.rotation.domain.RotationPatternDayBreak;

import java.util.UUID;

public record RotationPatternDayBreakDto(
        UUID id,
        String breakType,
        int startOffsetMinutes,
        int durationMinutes,
        Boolean isComputable,
        Boolean reducesCoverage
) {
    public static RotationPatternDayBreakDto from(RotationPatternDayBreak b) {
        return new RotationPatternDayBreakDto(
                b.id(),
                b.breakType(),
                b.startOffsetMinutes(),
                b.durationMinutes(),
                b.isComputable(),
                b.reducesCoverage()
        );
    }

    public RotationPatternDayBreak toDomain() {
        return new RotationPatternDayBreak(
                id != null ? id : UUID.randomUUID(),
                breakType != null ? breakType : "DESCANSO_PRINCIPAL",
                startOffsetMinutes,
                durationMinutes,
                Boolean.TRUE.equals(isComputable),
                reducesCoverage == null || reducesCoverage
        );
    }
}
