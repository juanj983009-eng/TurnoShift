package com.turnoshift.attendance.domain;

/**
 * Totales globales del reporte operativo de horas de asistencia.
 */
public record AttendanceHoursGlobalSummary(
        int totalEmployees,
        int totalClosedRecords,
        int totalOpenRecords,
        int totalCorrectedRecords,
        long totalDurationSeconds,
        String totalDurationFormatted,
        long totalGrossDurationSeconds,
        String totalGrossDurationFormatted,
        long totalComputableBreakSeconds,
        String totalComputableBreakFormatted,
        long totalNonComputableBreakSeconds,
        String totalNonComputableBreakFormatted
) {
    public AttendanceHoursGlobalSummary(
            int totalEmployees,
            int totalClosedRecords,
            int totalOpenRecords,
            int totalCorrectedRecords,
            long totalDurationSeconds,
            String totalDurationFormatted
    ) {
        this(
                totalEmployees,
                totalClosedRecords,
                totalOpenRecords,
                totalCorrectedRecords,
                totalDurationSeconds,
                totalDurationFormatted,
                totalDurationSeconds,
                totalDurationFormatted,
                0L,
                "0m",
                0L,
                "0m"
        );
    }
}
