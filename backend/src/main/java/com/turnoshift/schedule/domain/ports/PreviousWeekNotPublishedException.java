package com.turnoshift.schedule.domain.ports;

import com.turnoshift.schedule.domain.ScheduleDomainException;

/**
 * Excepción lanzada cuando se intenta copiar una semana anterior que no cuenta con publicación oficial.
 */
public class PreviousWeekNotPublishedException extends ScheduleDomainException {

    public PreviousWeekNotPublishedException(String message) {
        super(message);
    }
}
