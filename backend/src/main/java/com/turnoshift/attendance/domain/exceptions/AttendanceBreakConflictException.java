package com.turnoshift.attendance.domain.exceptions;

/**
 * Excepción lanzada cuando ocurre un conflicto de concurrencia optimista al modificar una pausa.
 */
public class AttendanceBreakConflictException extends RuntimeException {
    public AttendanceBreakConflictException(String message) {
        super(message);
    }
}
