package com.turnoshift.attendance.domain.exceptions;

/**
 * Lanzada cuando se intenta registrar una salida sin existir previamente una jornada abierta.
 */
public class NoOpenAttendanceRecordException extends RuntimeException {
    public NoOpenAttendanceRecordException(String message) {
        super(message);
    }
}
