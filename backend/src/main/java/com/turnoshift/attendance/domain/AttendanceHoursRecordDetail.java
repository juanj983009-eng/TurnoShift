package com.turnoshift.attendance.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * Detalle de una jornada de asistencia que intersecta el rango operativo consultado.
 */
public record AttendanceHoursRecordDetail(
        UUID recordId,
        Instant clockInAt,
        Instant clockOutAt,
        AttendanceRecordStatus status,
        boolean isCorrected,
        Long effectiveDurationSeconds,
        String effectiveDurationFormatted,
        boolean crossesBoundary,
        Long grossDurationSeconds,
        String grossDurationFormatted,
        Long computableBreakSeconds,
        String computableBreakFormatted,
        Long nonComputableBreakSeconds,
        String nonComputableBreakFormatted
) {
    public AttendanceHoursRecordDetail(
            UUID recordId,
            Instant clockInAt,
            Instant clockOutAt,
            AttendanceRecordStatus status,
            boolean isCorrected,
            Long effectiveDurationSeconds,
            String effectiveDurationFormatted,
            boolean crossesBoundary
    ) {
        this(
                recordId,
                clockInAt,
                clockOutAt,
                status,
                isCorrected,
                effectiveDurationSeconds,
                effectiveDurationFormatted,
                crossesBoundary,
                effectiveDurationSeconds,
                effectiveDurationFormatted,
                0L,
                "0m",
                0L,
                "0m"
        );
    }
}
