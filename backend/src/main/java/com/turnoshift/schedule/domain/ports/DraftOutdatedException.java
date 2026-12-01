package com.turnoshift.schedule.domain.ports;

import com.turnoshift.schedule.domain.ScheduleDomainException;

/**
 * Excepción lanzada cuando un borrador ha quedado obsoleto porque se publicó una nueva versión
 * del cuadrante (RN-030, HTTP 409).
 */
public class DraftOutdatedException extends ScheduleDomainException {

    public DraftOutdatedException(String message) {
        super(message);
    }
}
