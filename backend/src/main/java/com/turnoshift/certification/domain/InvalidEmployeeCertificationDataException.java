package com.turnoshift.certification.domain;

public class InvalidEmployeeCertificationDataException extends RuntimeException {
    public InvalidEmployeeCertificationDataException(String message) {
        super(message);
    }
}
