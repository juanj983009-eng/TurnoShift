package com.turnoshift.vacation.domain.exceptions;

public class VacationBalanceNotFoundException extends RuntimeException {
    public VacationBalanceNotFoundException(String message) {
        super(message);
    }
}
