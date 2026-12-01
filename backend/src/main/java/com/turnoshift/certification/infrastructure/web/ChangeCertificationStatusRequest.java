package com.turnoshift.certification.infrastructure.web;

public record ChangeCertificationStatusRequest(
        Boolean isActive,
        Long expectedLockVersion
) {
}
