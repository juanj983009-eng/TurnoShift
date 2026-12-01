package com.turnoshift.vacation.domain.exceptions;

public class DuplicateVacationBalanceException extends RuntimeException {
    public DuplicateVacationBalanceException(String message) {
        super(message);
    }

    public DuplicateVacationBalanceException(String message, Throwable cause) {
        super(message, cause);
    }
}
