package com.turnoshift.team.infrastructure.web;

public record CreateEmployeeUserAccountRequest(
        String email,
        String role,
        Boolean sendEmail
) {
    public CreateEmployeeUserAccountRequest(String email, String role) {
        this(email, role, true);
    }
}
