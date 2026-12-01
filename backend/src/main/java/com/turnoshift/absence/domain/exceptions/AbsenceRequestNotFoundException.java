package com.turnoshift.absence.domain.exceptions;

public class AbsenceRequestNotFoundException extends RuntimeException {
    public AbsenceRequestNotFoundException(String message) {
        super(message);
    }
}
