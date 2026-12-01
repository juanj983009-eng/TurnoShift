package com.turnoshift.certification.application;

import com.turnoshift.certification.domain.EmployeeCertificationStatus;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Vista enriquecida de acreditación de un colaborador con metadatos de la certificación.
 */
public record EmployeeCertificationView(
        UUID id,
        UUID organizationId,
        UUID employeeId,
        UUID certificationId,
        String certificationCode,
        String certificationName,
        LocalDate validFrom,
        LocalDate validUntil,
        EmployeeCertificationStatus status,
        Instant revokedAt,
        UUID revokedByUserId,
        String revocationReason,
        long lockVersion,
        Instant createdAt,
        Instant updatedAt
) {
}
