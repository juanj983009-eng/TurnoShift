package com.turnoshift.schedule.domain.ports;

import com.turnoshift.schedule.domain.ScheduleDomainException;

/**
 * Excepción lanzada cuando una asignación tiene horario fuera de los límites de la semana de planificación (PROP-I3-01, HTTP 400).
 */
public class AssignmentOutsideWeekException extends ScheduleDomainException {

    public AssignmentOutsideWeekException(String message) {
        super(message);
    }
}
