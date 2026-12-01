package com.turnoshift.schedule.domain.validation;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Instantánea inmutable de una acreditación activa de colaborador para evaluación pura en el motor.
 */
public record EmployeeCertificationSnapshot(
        UUID certificationId,
        String certificationCode,
        Instant validFromUtc,
        Instant validUntilUtcExclusive,
        boolean isActive
) {
    public EmployeeCertificationSnapshot {
        Objects.requireNonNull(certificationId, "certificationId no puede ser nulo");
        Objects.requireNonNull(certificationCode, "certificationCode no puede ser nulo");
        Objects.requireNonNull(validFromUtc, "validFromUtc no puede ser nulo");
    }

    public boolean covers(Instant startsAt, Instant endsAt) {
        if (!isActive) {
            return false;
        }
        boolean startCovered = !validFromUtc.isAfter(startsAt);
        boolean endCovered = (validUntilUtcExclusive == null) || !validUntilUtcExclusive.isBefore(endsAt);
        return startCovered && endCovered;
    }
}
