package com.turnoshift.attendance.domain;

import java.util.List;
import java.util.UUID;

/**
 * Resumen consolidado de horas y jornadas de asistencia de un colaborador en el rango consultado.
 */
public record AttendanceHoursEmployeeSummary(
        UUID employeeId,
        String employeeCode,
        String employeeDisplayName,
        int closedRecordsCount,
        int openRecordsCount,
        int correctedRecordsCount,
        long totalDurationSeconds,
        String totalDurationFormatted,
        List<AttendanceHoursRecordDetail> records,
        long grossDurationSeconds,
        String grossDurationFormatted,
        long computableBreakSeconds,
        String computableBreakFormatted,
        long nonComputableBreakSeconds,
        String nonComputableBreakFormatted
) {
    public AttendanceHoursEmployeeSummary(
            UUID employeeId,
            String employeeCode,
            String employeeDisplayName,
            int closedRecordsCount,
            int openRecordsCount,
            int correctedRecordsCount,
            long totalDurationSeconds,
            String totalDurationFormatted,
            List<AttendanceHoursRecordDetail> records
    ) {
        this(
                employeeId,
                employeeCode,
                employeeDisplayName,
                closedRecordsCount,
                openRecordsCount,
                correctedRecordsCount,
                totalDurationSeconds,
                totalDurationFormatted,
                records,
                totalDurationSeconds,
                totalDurationFormatted,
                0L,
                "0m",
                0L,
                "0m"
        );
    }
}
