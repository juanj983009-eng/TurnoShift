package com.turnoshift.organization.domain;

public class InvalidSiteDataException extends RuntimeException {
    public InvalidSiteDataException(String message) {
        super(message);
    }
}
