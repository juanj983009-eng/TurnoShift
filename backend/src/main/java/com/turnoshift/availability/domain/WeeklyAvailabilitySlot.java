package com.turnoshift.availability.domain;

import java.time.LocalTime;
import java.util.Objects;
import java.util.UUID;

/**
 * Franja recurrente de disponibilidad habitual semanal para un colaborador.
 * Representa una franja horaria en horario local de la organización para un día específico
 * de la semana (1 = Lunes, ..., 7 = Domingo según ISO-8601).
 */
public record WeeklyAvailabilitySlot(
        UUID id,
        UUID organizationId,
        UUID employeeId,
        int dayOfWeek,
        LocalTime startTime,
        LocalTime endTime
) {
    public WeeklyAvailabilitySlot {
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(startTime, "startTime no puede ser nulo");
        Objects.requireNonNull(endTime, "endTime no puede ser nulo");
        if (dayOfWeek < 1 || dayOfWeek > 7) {
            throw new IllegalArgumentException("dayOfWeek debe estar entre 1 (Lunes) y 7 (Domingo). Recibido: " + dayOfWeek);
        }
        if (!startTime.isBefore(endTime)) {
            throw new IllegalArgumentException("startTime debe ser anterior a endTime (" + startTime + " >= " + endTime + ")");
        }
    }
}
