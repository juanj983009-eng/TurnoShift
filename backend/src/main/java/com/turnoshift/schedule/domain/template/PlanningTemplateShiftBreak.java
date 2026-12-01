package com.turnoshift.schedule.domain.template;

import java.util.Objects;
import java.util.UUID;

/**
 * Subintervalo de pausa planificada recurrente contenido en un turno de plantilla semanal.
 * Se expresa como offset relativo al inicio del turno y duración en minutos.
 */
public record PlanningTemplateShiftBreak(
        UUID id,
        String breakType,
        int startOffsetMinutes,
        int durationMinutes,
        boolean isComputable,
        boolean reducesCoverage
) {
    public PlanningTemplateShiftBreak {
        Objects.requireNonNull(breakType, "breakType no puede ser nulo");
        if (id == null) {
            id = UUID.randomUUID();
        }
        if (startOffsetMinutes < 0) {
            throw new IllegalArgumentException("startOffsetMinutes debe ser mayor o igual a 0");
        }
        if (durationMinutes <= 0) {
            throw new IllegalArgumentException("durationMinutes debe ser mayor a 0");
        }
    }
}
