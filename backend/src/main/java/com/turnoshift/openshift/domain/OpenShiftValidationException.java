package com.turnoshift.openshift.domain;

public class OpenShiftValidationException extends RuntimeException {
    public OpenShiftValidationException(String message) {
        super(message);
    }
}
