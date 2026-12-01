package com.turnoshift.identity.infrastructure.web;

public record PasswordResetRequestResponse(String message, String resetLink) { }
