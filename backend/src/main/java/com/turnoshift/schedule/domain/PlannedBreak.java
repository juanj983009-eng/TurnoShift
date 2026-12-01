package com.turnoshift.schedule.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Subintervalo de pausa planificada contenido estrictamente dentro de un turno.
 */
public record PlannedBreak(
        UUID id,
        String breakType,
        Instant breakStart,
        Instant breakEnd,
        boolean isComputable,
        boolean reducesCoverage
) {
    public PlannedBreak {
        Objects.requireNonNull(breakType, "breakType no puede ser nulo");
        Objects.requireNonNull(breakStart, "breakStart no puede ser nulo");
        Objects.requireNonNull(breakEnd, "breakEnd no puede ser nulo");

        if (id == null) {
            id = UUID.randomUUID();
        }

        if (!breakStart.isBefore(breakEnd)) {
            throw new ScheduleDomainException("breakStart debe ser estrictamente anterior a breakEnd");
        }
    }

    public int durationMinutes() {
        return (int) Duration.between(breakStart, breakEnd).toMinutes();
    }

    public boolean overlaps(PlannedBreak other) {
        Objects.requireNonNull(other, "other no puede ser nulo");
        return this.breakStart.isBefore(other.breakEnd) && other.breakStart.isBefore(this.breakEnd);
    }
}
