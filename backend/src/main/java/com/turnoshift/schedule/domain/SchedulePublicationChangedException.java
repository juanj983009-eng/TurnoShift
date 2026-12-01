package com.turnoshift.schedule.domain;

/**
 * Excepción de dominio lanzada cuando la publicación oficial esperada de un horario semanal
 * no coincide con la versión vigente en el servidor, o cuando la publicación fue modificada
 * concurrentemente durante la lectura para exportación (RN-055).
 */
public class SchedulePublicationChangedException extends ScheduleDomainException {

    public SchedulePublicationChangedException(String message) {
        super(message);
    }
}
