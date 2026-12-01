package com.turnoshift.attendance.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Reporte operativo de horas y jornadas de asistencia en la organización.
 */
public record AttendanceHoursReport(
        LocalDate startDate,
        LocalDate endDate,
        Instant rangeStart,
        Instant rangeEnd,
        String timeZone,
        List<AttendanceHoursEmployeeSummary> items,
        AttendanceHoursGlobalSummary summary
) {}
