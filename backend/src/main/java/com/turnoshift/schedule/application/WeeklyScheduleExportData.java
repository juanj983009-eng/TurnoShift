package com.turnoshift.schedule.application;

import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.SchedulePublication;

import java.util.List;
import java.util.Objects;

/**
 * Fotografía inmutable y coherente de la publicación oficial semanal, sus asignaciones
 * publicadas y los turnos de frontera entrantes para la generación de la exportación Excel (RN-055 / RN-056).
 */
public record WeeklyScheduleExportData(
        Schedule schedule,
        SchedulePublication publication,
        List<PublishedShiftRecord> publishedShifts,
        List<PublishedShiftRecord> incomingFrontierShifts,
        SchedulePublication previousPublication
) {

    public WeeklyScheduleExportData {
        Objects.requireNonNull(schedule, "schedule no puede ser nulo");
        Objects.requireNonNull(publication, "publication no puede ser nulo");
        publishedShifts = publishedShifts == null ? List.of() : List.copyOf(publishedShifts);
        incomingFrontierShifts = incomingFrontierShifts == null ? List.of() : List.copyOf(incomingFrontierShifts);
    }
}
