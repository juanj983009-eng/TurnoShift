package com.turnoshift.schedule.domain.ports;

import com.turnoshift.schedule.domain.ScheduleDomainException;

public class TemplateNotFoundException extends ScheduleDomainException {
    public TemplateNotFoundException(String message) {
        super(message);
    }
}
