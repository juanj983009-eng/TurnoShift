package com.turnoshift.shiftdrop.domain;

public class ShiftDropConflictException extends ShiftDropDomainException {

    public ShiftDropConflictException(String message) {
        super(message);
    }

    public ShiftDropConflictException(String message, Throwable cause) {
        super(message, cause);
    }
}
