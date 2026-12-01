package com.turnoshift.certification.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Entidad de dominio inmutable que representa la exigencia obligatoria de una certificación
 * para poder prestar servicio en un puesto de trabajo.
 */
public record PositionCertificationRequirement(
        UUID organizationId,
        UUID positionId,
        UUID certificationId,
        Instant createdAt,
        UUID createdByUserId
) {
    public PositionCertificationRequirement {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(positionId, "positionId no puede ser nulo");
        Objects.requireNonNull(certificationId, "certificationId no puede ser nulo");
        Objects.requireNonNull(createdAt, "createdAt no puede ser nulo");
        Objects.requireNonNull(createdByUserId, "createdByUserId no puede ser nulo");
    }

    public static PositionCertificationRequirement create(
            UUID organizationId,
            UUID positionId,
            UUID certificationId,
            UUID createdByUserId,
            Instant createdAt
    ) {
        return new PositionCertificationRequirement(
                organizationId,
                positionId,
                certificationId,
                createdAt,
                createdByUserId
        );
    }
}
