package com.turnoshift.availability.domain;

import java.time.LocalTime;
import java.util.Objects;

/**
 * Comando para registrar o actualizar una franja recurrente de disponibilidad habitual.
 */
public record WeeklyAvailabilitySlotCommand(
        int dayOfWeek,
        LocalTime startTime,
        LocalTime endTime
) {
    public WeeklyAvailabilitySlotCommand {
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
