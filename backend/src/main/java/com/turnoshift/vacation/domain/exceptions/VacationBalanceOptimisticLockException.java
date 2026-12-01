package com.turnoshift.vacation.domain.exceptions;

public class VacationBalanceOptimisticLockException extends RuntimeException {
    public VacationBalanceOptimisticLockException(String message) {
        super(message);
    }
}
