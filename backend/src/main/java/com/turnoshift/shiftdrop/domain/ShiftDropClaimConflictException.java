package com.turnoshift.shiftdrop.domain;

public class ShiftDropClaimConflictException extends ShiftDropDomainException {

    public ShiftDropClaimConflictException(String message) {
        super(message);
    }

    public ShiftDropClaimConflictException(String message, Throwable cause) {
        super(message, cause);
    }
}
