package com.turnoshift.team.domain;

public class InvalidAccountRoleException extends RuntimeException {
    public InvalidAccountRoleException(String message) {
        super(message);
    }
}
