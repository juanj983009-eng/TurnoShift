package com.turnoshift.team.domain;

public class PasswordAlreadySetException extends RuntimeException {
    public PasswordAlreadySetException(String message) {
        super(message);
    }
}
