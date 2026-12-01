package com.turnoshift.schedule.domain.ports;

import com.turnoshift.schedule.domain.ScheduleDomainException;

/**
 * Excepción lanzada cuando ya existe un borrador abierto para la misma semana y sede (HTTP 409).
 */
public class DraftAlreadyExistsException extends ScheduleDomainException {

    public DraftAlreadyExistsException(String message) {
        super(message);
    }
}
