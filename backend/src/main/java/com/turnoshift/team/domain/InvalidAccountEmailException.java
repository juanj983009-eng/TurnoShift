package com.turnoshift.team.domain;

public class InvalidAccountEmailException extends RuntimeException {
    public InvalidAccountEmailException(String message) {
        super(message);
    }
}
