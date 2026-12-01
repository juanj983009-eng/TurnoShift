package com.turnoshift.schedule.domain.ports;

import com.turnoshift.schedule.domain.ScheduleDomainException;

/**
 * Excepción lanzada cuando se intenta publicar un cuadrante sin turnos sin haber proporcionado confirmación
 * y motivo explícito (DEC-03, HTTP 409).
 */
public class EmptyScheduleConfirmationRequiredException extends ScheduleDomainException {

    public EmptyScheduleConfirmationRequiredException(String message) {
        super(message);
    }
}
