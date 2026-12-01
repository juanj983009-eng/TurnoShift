package com.turnoshift.certification.infrastructure.web;

import java.time.LocalDate;
import java.util.UUID;

public record GrantEmployeeCertificationRequest(
        UUID certificationId,
        LocalDate validFrom,
        LocalDate validUntil
) {
}
