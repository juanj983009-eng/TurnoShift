package com.turnoshift.attendance.domain.exceptions;

/**
 * Lanzada cuando se intenta registrar una entrada para un colaborador que ya cuenta con una jornada abierta.
 */
public class OpenAttendanceRecordAlreadyExistsException extends RuntimeException {
    public OpenAttendanceRecordAlreadyExistsException(String message) {
        super(message);
    }
}
