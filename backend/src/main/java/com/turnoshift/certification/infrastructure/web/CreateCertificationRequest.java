package com.turnoshift.certification.infrastructure.web;

public record CreateCertificationRequest(
        String code,
        String name,
        String description
) {
}
