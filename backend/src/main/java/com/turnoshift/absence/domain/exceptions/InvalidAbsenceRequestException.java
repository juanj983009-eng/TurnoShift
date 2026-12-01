package com.turnoshift.absence.domain.exceptions;

public class InvalidAbsenceRequestException extends RuntimeException {
    public InvalidAbsenceRequestException(String message) {
        super(message);
    }
}
