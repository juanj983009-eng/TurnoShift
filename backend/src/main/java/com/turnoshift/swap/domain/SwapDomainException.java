package com.turnoshift.swap.domain;

public class SwapDomainException extends RuntimeException {
    public SwapDomainException(String message) {
        super(message);
    }

    public SwapDomainException(String message, Throwable cause) {
        super(message, cause);
    }
}
