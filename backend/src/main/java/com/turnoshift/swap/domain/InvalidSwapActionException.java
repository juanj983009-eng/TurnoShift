package com.turnoshift.swap.domain;

public class InvalidSwapActionException extends SwapDomainException {
    public InvalidSwapActionException(String message) {
        super(message);
    }
}
