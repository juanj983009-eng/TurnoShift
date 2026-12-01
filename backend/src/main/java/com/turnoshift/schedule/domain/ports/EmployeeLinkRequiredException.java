package com.turnoshift.schedule.domain.ports;

import com.turnoshift.schedule.domain.ScheduleDomainException;

/**
 * Excepción lanzada cuando un usuario intenta consultar un horario personal sin tener un empleado vinculado a su cuenta (HTTP 403).
 */
public class EmployeeLinkRequiredException extends ScheduleDomainException {

    public EmployeeLinkRequiredException(String message) {
        super(message);
    }
}
