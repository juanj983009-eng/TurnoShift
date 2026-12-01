package com.turnoshift.rotation.domain;

import com.turnoshift.schedule.domain.ScheduleDomainException;

/**
 * Excepción base para el dominio de patrones y rotaciones cíclicas (Bloque 6).
 */
public class RotationDomainException extends ScheduleDomainException {

    public RotationDomainException(String message) {
        super(message);
    }

    public RotationDomainException(String message, Throwable cause) {
        super(message, cause);
    }
}
