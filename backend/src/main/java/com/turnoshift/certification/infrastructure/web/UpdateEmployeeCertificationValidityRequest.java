package com.turnoshift.certification.infrastructure.web;

import java.time.LocalDate;

public record UpdateEmployeeCertificationValidityRequest(
        LocalDate validFrom,
        LocalDate validUntil,
        Long expectedLockVersion
) {
}
