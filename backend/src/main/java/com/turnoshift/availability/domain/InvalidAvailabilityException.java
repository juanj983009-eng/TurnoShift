package com.turnoshift.availability.domain;

/**
 * Excepción lanzada cuando los datos de disponibilidad semanal son inválidos.
 */
public class InvalidAvailabilityException extends RuntimeException {
    public InvalidAvailabilityException(String message) {
        super(message);
    }
}
