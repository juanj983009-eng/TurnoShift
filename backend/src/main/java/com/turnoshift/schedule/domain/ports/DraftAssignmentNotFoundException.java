package com.turnoshift.schedule.domain.ports;

import com.turnoshift.schedule.domain.ScheduleDomainException;

/**
 * Excepción lanzada cuando una línea de asignación de borrador no existe (HTTP 404).
 */
public class DraftAssignmentNotFoundException extends ScheduleDomainException {

    public DraftAssignmentNotFoundException(String message) {
        super(message);
    }
}
