package com.turnoshift.schedule.domain.ports;

import com.turnoshift.schedule.domain.ScheduleDomainException;

/**
 * Excepción lanzada cuando un borrador no pertenece al cuadrante (sede y semana) consultado (HTTP 400).
 */
public class DraftScheduleMismatchException extends ScheduleDomainException {

    public DraftScheduleMismatchException(String message) {
        super(message);
    }
}
