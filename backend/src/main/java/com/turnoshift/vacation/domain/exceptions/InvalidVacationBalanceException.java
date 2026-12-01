package com.turnoshift.vacation.domain.exceptions;

public class InvalidVacationBalanceException extends RuntimeException {
    public InvalidVacationBalanceException(String message) {
        super(message);
    }
}
