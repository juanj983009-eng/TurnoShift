package com.turnoshift.absence.domain.exceptions;

public class AbsenceRequestConflictException extends RuntimeException {
    public AbsenceRequestConflictException(String message) {
        super(message);
    }
}
