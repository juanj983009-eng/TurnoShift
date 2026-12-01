package com.turnoshift.schedule.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * Vista de lectura del cuadrante semanal personal para un colaborador.
 */
public record MyWeeklyScheduleView(
        LocalDate weekStart,
        LocalDate weekEndExclusive,
        String siteName,
        String timezoneId,
        MyScheduleStatus scheduleStatus,
        Integer publicationNumber,
        Instant publishedAt,
        int totalPlannedMinutes,
        List<MyPublishedShiftItem> shifts
) {
    public MyWeeklyScheduleView {
        Objects.requireNonNull(weekStart, "weekStart no puede ser nulo");
        Objects.requireNonNull(weekEndExclusive, "weekEndExclusive no puede ser nulo");
        Objects.requireNonNull(siteName, "siteName no puede ser nulo");
        Objects.requireNonNull(timezoneId, "timezoneId no puede ser nulo");
        Objects.requireNonNull(scheduleStatus, "scheduleStatus no puede ser nulo");
        shifts = shifts == null ? List.of() : List.copyOf(shifts);
    }
}
