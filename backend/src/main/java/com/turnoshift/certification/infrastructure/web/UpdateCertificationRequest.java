package com.turnoshift.certification.infrastructure.web;

public record UpdateCertificationRequest(
        String name,
        String description,
        Long expectedLockVersion
) {
}
