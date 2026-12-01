package com.turnoshift.schedule.domain.ports;

import com.turnoshift.schedule.domain.ScheduleDomainException;

/**
 * Excepción lanzada cuando un turno copiado cae en una discontinuidad de horario de verano
 * (hora inexistente por adelanto o ambigua por retraso en la zona horaria oficial).
 */
public class TimezoneTransitionConflictException extends ScheduleDomainException {

    public TimezoneTransitionConflictException(String message) {
        super(message);
    }
}
