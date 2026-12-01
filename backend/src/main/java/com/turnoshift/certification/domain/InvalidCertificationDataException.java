package com.turnoshift.certification.domain;

public class InvalidCertificationDataException extends RuntimeException {
    public InvalidCertificationDataException(String message) {
        super(message);
    }
}
