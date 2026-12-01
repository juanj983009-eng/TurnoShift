package com.turnoshift.certification.infrastructure.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.turnoshift.certification.application.ComplianceImpact;
import com.turnoshift.certification.domain.Certification;

import java.time.Instant;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record CertificationResponse(
        UUID id,
        String code,
        String name,
        String description,
        boolean isActive,
        long lockVersion,
        Instant createdAt,
        Instant updatedAt,
        @JsonProperty("complianceImpact") ComplianceImpact complianceImpact
) {
    public static CertificationResponse from(Certification cert) {
        return from(cert, null);
    }

    public static CertificationResponse from(Certification cert, ComplianceImpact complianceImpact) {
        return new CertificationResponse(
                cert.id(),
                cert.code(),
                cert.name(),
                cert.description(),
                cert.isActive(),
                cert.lockVersion(),
                cert.createdAt(),
                cert.updatedAt(),
                complianceImpact
        );
    }
}
