package com.turnoshift.schedule.domain.ports;

import com.turnoshift.schedule.domain.ScheduleDomainException;

/**
 * Excepción lanzada cuando un borrador no se encuentra en estado editable BORRADOR (HTTP 409).
 */
public class DraftNotEditableException extends ScheduleDomainException {

    public DraftNotEditableException(String message) {
        super(message);
    }
}
