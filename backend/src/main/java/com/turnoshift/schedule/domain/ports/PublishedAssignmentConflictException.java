package com.turnoshift.schedule.domain.ports;

import com.turnoshift.schedule.domain.PublishedShiftRecord;

import java.util.List;

/**
 * Excepción de dominio lanzada cuando una operación en un colaborador o indisponibilidad
 * entra en conflicto con turnos publicados vigentes en el futuro.
 */
public class PublishedAssignmentConflictException extends RuntimeException {

    private final List<PublishedShiftRecord> conflictingShifts;

    public PublishedAssignmentConflictException(String message) {
        this(message, List.of());
    }

    public PublishedAssignmentConflictException(String message, Throwable cause) {
        super(message, cause);
        this.conflictingShifts = List.of();
    }

    public PublishedAssignmentConflictException(String message, List<PublishedShiftRecord> conflictingShifts) {
        super(message);
        this.conflictingShifts = conflictingShifts != null ? List.copyOf(conflictingShifts) : List.of();
    }

    public List<PublishedShiftRecord> getConflictingShifts() {
        return conflictingShifts;
    }
}

