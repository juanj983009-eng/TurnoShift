package com.turnoshift.attendance.domain.exceptions;

/**
 * Lanzada cuando no se localiza un registro de asistencia por su ID y organización.
 */
public class AttendanceRecordNotFoundException extends RuntimeException {
    public AttendanceRecordNotFoundException(String message) {
        super(message);
    }
}
