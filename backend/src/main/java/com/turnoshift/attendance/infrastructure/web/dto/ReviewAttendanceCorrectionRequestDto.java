package com.turnoshift.attendance.infrastructure.web.dto;

/**
 * DTO para la revisión o rechazo de una solicitud de corrección de asistencia.
 */
public record ReviewAttendanceCorrectionRequestDto(
        String comment
) {
}
