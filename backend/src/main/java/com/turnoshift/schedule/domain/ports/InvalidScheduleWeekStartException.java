package com.turnoshift.schedule.domain.ports;

import com.turnoshift.schedule.domain.ScheduleDomainException;

/**
 * Excepción lanzada cuando una fecha no corresponde a un lunes canónico (HTTP 400).
 */
public class InvalidScheduleWeekStartException extends ScheduleDomainException {

    public InvalidScheduleWeekStartException(String message) {
        super(message);
    }
}
