package com.turnoshift.schedule.domain.ports;

import com.turnoshift.schedule.domain.ScheduleDomainException;

/**
 * Excepción lanzada cuando se intenta crear, modificar o eliminar una asignación cuyo horario de inicio
 * ya ha comenzado o quedado en el pasado relativo a la hora actual (RN-031, HTTP 409).
 */
public class PastShiftModificationProhibitedException extends ScheduleDomainException {

    public PastShiftModificationProhibitedException(String message) {
        super(message);
    }
}
