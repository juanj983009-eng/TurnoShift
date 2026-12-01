package com.turnoshift.schedule.domain.ports;

import com.turnoshift.schedule.domain.ScheduleDomainException;

/**
 * Excepción lanzada cuando la organización carece de una política operativa activa configurada (HTTP 409).
 */
public class PolicyNotConfiguredException extends ScheduleDomainException {

    public PolicyNotConfiguredException(String message) {
        super(message);
    }
}
