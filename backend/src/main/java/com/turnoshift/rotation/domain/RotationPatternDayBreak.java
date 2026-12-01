package com.turnoshift.rotation.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * Representa una pausa intrajornada prevista dentro de un día laborable de un patrón de rotación.
 * Se expresa mediante offset relativo al inicio del turno y duración en minutos.
 */
public record RotationPatternDayBreak(
        UUID id,
        String breakType,
        int startOffsetMinutes,
        int durationMinutes,
        boolean isComputable,
        boolean reducesCoverage
) {
    public RotationPatternDayBreak {
        if (id == null) {
            id = UUID.randomUUID();
        }
        Objects.requireNonNull(breakType, "breakType no puede ser nulo");
        if (breakType.isBlank()) {
            throw new InvalidRotationPatternException("El tipo de pausa no puede estar vacío");
        }
        if (startOffsetMinutes < 0) {
            throw new InvalidRotationPatternException("startOffsetMinutes debe ser mayor o igual a 0. Recibido: " + startOffsetMinutes);
        }
        if (durationMinutes <= 0) {
            throw new InvalidRotationPatternException("durationMinutes debe ser mayor a 0. Recibido: " + durationMinutes);
        }
    }

    public int endOffsetMinutes() {
        return startOffsetMinutes + durationMinutes;
    }

    public boolean overlaps(RotationPatternDayBreak other) {
        Objects.requireNonNull(other, "other no puede ser nulo");
        return this.startOffsetMinutes < other.endOffsetMinutes() && other.startOffsetMinutes < this.endOffsetMinutes();
    }
}
