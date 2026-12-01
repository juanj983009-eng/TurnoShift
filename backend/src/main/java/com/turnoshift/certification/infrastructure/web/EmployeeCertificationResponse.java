package com.turnoshift.certification.infrastructure.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.turnoshift.certification.application.ComplianceImpact;
import com.turnoshift.certification.application.EmployeeCertificationView;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record EmployeeCertificationResponse(
        UUID id,
        UUID organizationId,
        UUID employeeId,
        UUID certificationId,
        String certificationCode,
        String certificationName,
        LocalDate validFrom,
        LocalDate validUntil,
        String status,
        Instant revokedAt,
        UUID revokedByUserId,
        String revocationReason,
        long lockVersion,
        Instant createdAt,
        Instant updatedAt,
        @JsonProperty("complianceImpact") ComplianceImpact complianceImpact
) {
    public static EmployeeCertificationResponse from(EmployeeCertificationView view) {
        return from(view, null);
    }

    public static EmployeeCertificationResponse from(EmployeeCertificationView view, ComplianceImpact complianceImpact) {
        return new EmployeeCertificationResponse(
                view.id(),
                view.organizationId(),
                view.employeeId(),
                view.certificationId(),
                view.certificationCode(),
                view.certificationName(),
                view.validFrom(),
                view.validUntil(),
                view.status().name(),
                view.revokedAt(),
                view.revokedByUserId(),
                view.revocationReason(),
                view.lockVersion(),
                view.createdAt(),
                view.updatedAt(),
                complianceImpact
        );
    }
}
