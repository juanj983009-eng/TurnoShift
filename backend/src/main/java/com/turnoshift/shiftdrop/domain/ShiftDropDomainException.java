package com.turnoshift.shiftdrop.domain;

public class ShiftDropDomainException extends RuntimeException {

    public ShiftDropDomainException(String message) {
        super(message);
    }

    public ShiftDropDomainException(String message, Throwable cause) {
        super(message, cause);
    }
}
