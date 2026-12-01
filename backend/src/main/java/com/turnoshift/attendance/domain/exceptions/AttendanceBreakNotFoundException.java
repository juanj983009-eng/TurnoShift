package com.turnoshift.attendance.domain.exceptions;

/**
 * Excepción lanzada cuando no se encuentra un registro de pausa con el identificador provisto.
 */
public class AttendanceBreakNotFoundException extends RuntimeException {
    public AttendanceBreakNotFoundException(String message) {
        super(message);
    }
}
