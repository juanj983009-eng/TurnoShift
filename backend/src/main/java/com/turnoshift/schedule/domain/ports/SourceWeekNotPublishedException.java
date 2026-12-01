package com.turnoshift.schedule.domain.ports;

import com.turnoshift.schedule.domain.ScheduleDomainException;

public class SourceWeekNotPublishedException extends ScheduleDomainException {
    public SourceWeekNotPublishedException(String message) {
        super(message);
    }
}
