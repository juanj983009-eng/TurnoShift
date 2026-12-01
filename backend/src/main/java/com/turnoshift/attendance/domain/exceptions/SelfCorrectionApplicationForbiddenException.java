package com.turnoshift.attendance.domain.exceptions;

/**
 * Excepción lanzada cuando un supervisor o administrador intenta aplicar una corrección sobre su propia solicitud.
 */
public class SelfCorrectionApplicationForbiddenException extends RuntimeException {
    public SelfCorrectionApplicationForbiddenException(String message) {
        super(message);
    }
}
