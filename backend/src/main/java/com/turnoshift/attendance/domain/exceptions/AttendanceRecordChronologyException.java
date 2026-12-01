package com.turnoshift.attendance.domain.exceptions;

/**
 * Lanzada cuando la hora de salida no es cronológicamente coherente con la entrada.
 */
public class AttendanceRecordChronologyException extends RuntimeException {
    public AttendanceRecordChronologyException(String message) {
        super(message);
    }
}
