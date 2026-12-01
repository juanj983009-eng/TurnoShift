package com.turnoshift.certification.infrastructure.web;

public record RevokeEmployeeCertificationRequest(
        String reason,
        Long expectedLockVersion
) {
}
