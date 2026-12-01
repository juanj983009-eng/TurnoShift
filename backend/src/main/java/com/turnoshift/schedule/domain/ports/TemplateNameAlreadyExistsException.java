package com.turnoshift.schedule.domain.ports;

import com.turnoshift.schedule.domain.ScheduleDomainException;

public class TemplateNameAlreadyExistsException extends ScheduleDomainException {
    public TemplateNameAlreadyExistsException(String message) {
        super(message);
    }
}
