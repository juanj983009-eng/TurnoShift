package com.turnoshift.schedule.domain.ports;

import com.turnoshift.schedule.domain.ScheduleDomainException;

/**
 * Excepción lanzada cuando el borrador solicitado no existe (HTTP 404).
 */
public class DraftNotFoundException extends ScheduleDomainException {

    public DraftNotFoundException(String message) {
        super(message);
    }
}
