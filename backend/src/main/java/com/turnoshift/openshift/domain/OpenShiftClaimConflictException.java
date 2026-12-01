package com.turnoshift.openshift.domain;

public class OpenShiftClaimConflictException extends RuntimeException {

    public OpenShiftClaimConflictException(String message) {
        super(message);
    }
}
