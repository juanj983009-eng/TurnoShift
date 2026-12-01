package com.turnoshift.schedule.domain.template;

import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Representa una definición de turno recurrente dentro de una plantilla de planificación semanal.
 * El tiempo se expresa en offsets de días respecto al lunes de la semana (0 = Lunes, 6 = Domingo)
 * y horas locales (start_time, end_time), permitiendo proyectar turnos diurnos y nocturnos.
 */
public record PlanningTemplateShift(
        UUID id,
        UUID organizationId,
        UUID templateId,
        int startDayOffset,
        LocalTime startTime,
        int endDayOffset,
        LocalTime endTime,
        int durationMinutes,
        UUID employeeId,
        UUID positionId,
        Instant createdAt,
        List<PlanningTemplateShiftBreak> breaks
) {
    public PlanningTemplateShift {
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(templateId, "templateId no puede ser nulo");
        Objects.requireNonNull(startTime, "startTime no puede ser nulo");
        Objects.requireNonNull(endTime, "endTime no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(positionId, "positionId no puede ser nulo");

        if (startDayOffset < 0 || startDayOffset > 6) {
            throw new IllegalArgumentException("startDayOffset debe estar entre 0 (Lunes) y 6 (Domingo)");
        }
        if (endDayOffset < startDayOffset || endDayOffset > startDayOffset + 1) {
            throw new IllegalArgumentException("endDayOffset debe ser igual o un día posterior a startDayOffset");
        }
        if (durationMinutes <= 0) {
            throw new IllegalArgumentException("durationMinutes debe ser mayor que 0");
        }
        breaks = (breaks == null) ? List.of() : List.copyOf(breaks);
    }

    public PlanningTemplateShift(
            UUID id,
            UUID organizationId,
            UUID templateId,
            int startDayOffset,
            LocalTime startTime,
            int endDayOffset,
            LocalTime endTime,
            int durationMinutes,
            UUID employeeId,
            UUID positionId,
            Instant createdAt
    ) {
        this(id, organizationId, templateId, startDayOffset, startTime, endDayOffset, endTime, durationMinutes, employeeId, positionId, createdAt, List.of());
    }
}
