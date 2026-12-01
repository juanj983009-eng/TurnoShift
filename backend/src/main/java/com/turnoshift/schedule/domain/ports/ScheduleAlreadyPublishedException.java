package com.turnoshift.schedule.domain.ports;

import com.turnoshift.schedule.domain.ScheduleDomainException;

public class ScheduleAlreadyPublishedException extends ScheduleDomainException {
    public ScheduleAlreadyPublishedException(String message) {
        super(message);
    }
}
