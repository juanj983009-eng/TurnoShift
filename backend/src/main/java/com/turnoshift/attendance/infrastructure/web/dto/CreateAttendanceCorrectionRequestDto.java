package com.turnoshift.attendance.infrastructure.web.dto;

import java.util.UUID;

/**
 * DTO para la creación de una solicitud de revisión/corrección de asistencia o pausas.
 */
public record CreateAttendanceCorrectionRequestDto(
        UUID attendanceRecordId,
        String targetField,
        String proposedDateTime,
        String reason,
        UUID attendanceBreakId,
        String breakType,
        String proposedBreakEnd
) {
    public CreateAttendanceCorrectionRequestDto(
            UUID attendanceRecordId,
            String targetField,
            String proposedDateTime,
            String reason
    ) {
        this(attendanceRecordId, targetField, proposedDateTime, reason, null, null, null);
    }
}
