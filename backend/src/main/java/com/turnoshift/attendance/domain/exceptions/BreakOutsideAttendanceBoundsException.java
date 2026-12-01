package com.turnoshift.attendance.domain.exceptions;

/**
 * Excepción lanzada cuando una corrección sobre una jornada o pausa intenta establecer límites
 * que dejan pausas fuera de la jornada, o una pausa fuera de su jornada contenedora.
 */
public class BreakOutsideAttendanceBoundsException extends RuntimeException {
    public BreakOutsideAttendanceBoundsException(String message) {
        super(message);
    }
}
