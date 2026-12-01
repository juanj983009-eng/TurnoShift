package com.turnoshift.attendance.infrastructure.web.dto;

/**
 * DTO que consolida el resultado atómico de la aplicación de una corrección:
 * solicitud actualizada, jornada actualizada y entrada de auditoría registrada.
 */
public record AttendanceCorrectionApplicationResponse(
        AttendanceCorrectionRequestResponse request,
        AttendanceRecordResponse record,
        AttendanceRecordCorrectionLogResponse log
) {}
