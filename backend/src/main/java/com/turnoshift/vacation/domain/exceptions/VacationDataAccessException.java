package com.turnoshift.vacation.domain.exceptions;

public class VacationDataAccessException extends RuntimeException {
    public VacationDataAccessException(String message) {
        super(message);
    }

    public VacationDataAccessException(String message, Throwable cause) {
        super(message, cause);
    }
}
