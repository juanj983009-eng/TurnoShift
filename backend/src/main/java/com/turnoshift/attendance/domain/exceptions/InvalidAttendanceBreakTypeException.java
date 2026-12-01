package com.turnoshift.attendance.domain.exceptions;

/**
 * Excepción lanzada cuando el tipo de pausa seleccionado es inexistente o se encuentra inactivo.
 */
public class InvalidAttendanceBreakTypeException extends RuntimeException {
    public InvalidAttendanceBreakTypeException(String message) {
        super(message);
    }
}
