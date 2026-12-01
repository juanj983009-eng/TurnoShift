package com.turnoshift.attendance.domain.exceptions;

/**
 * Excepción lanzada cuando ocurre un conflicto de concurrencia optimista al modificar un registro de asistencia.
 */
public class AttendanceRecordConflictException extends RuntimeException {
    public AttendanceRecordConflictException(String message) {
        super(message);
    }
}
