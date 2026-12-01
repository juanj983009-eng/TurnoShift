package com.turnoshift.identity.infrastructure.web;

public record PasswordResetRequest(String organizationCode, String email) { }
