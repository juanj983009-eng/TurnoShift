package com.turnoshift.vacation.infrastructure.web.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Detalle de un turno publicado en conflicto visible para el actor.
 */
public record ConflictingShiftDto(
        UUID shiftId,
        Instant startsAt,
        Instant endsAt,
        UUID siteId,
        String siteName,
        String positionName
) {
}
