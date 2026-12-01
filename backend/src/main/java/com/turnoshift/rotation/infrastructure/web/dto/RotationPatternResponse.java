package com.turnoshift.rotation.infrastructure.web.dto;

import com.turnoshift.rotation.domain.RotationPattern;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record RotationPatternResponse(
        UUID id,
        UUID siteId,
        String name,
        String description,
        int cycleLengthDays,
        boolean isActive,
        UUID createdByUserId,
        Instant createdAt,
        Instant updatedAt,
        List<RotationPatternDayDto> days
) {
    public static RotationPatternResponse from(RotationPattern p) {
        List<RotationPatternDayDto> dayDtos = p.days() != null
                ? p.days().stream().map(RotationPatternDayDto::from).toList()
                : List.of();
        return new RotationPatternResponse(
                p.id(),
                p.siteId(),
                p.name(),
                p.description(),
                p.cycleLengthDays(),
                p.isActive(),
                p.createdByUserId(),
                p.createdAt(),
                p.updatedAt(),
                dayDtos
        );
    }
}
