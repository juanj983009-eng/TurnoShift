package com.turnoshift.vacation.domain.exceptions;

public class InsufficientVacationBalanceException extends RuntimeException {
    public InsufficientVacationBalanceException(String message) {
        super(message);
    }
}
