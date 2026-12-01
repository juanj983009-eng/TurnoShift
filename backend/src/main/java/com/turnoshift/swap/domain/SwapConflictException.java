package com.turnoshift.swap.domain;

public class SwapConflictException extends SwapDomainException {
    public SwapConflictException(String message) {
        super(message);
    }
}
