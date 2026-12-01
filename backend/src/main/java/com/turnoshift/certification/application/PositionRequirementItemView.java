package com.turnoshift.certification.application;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Vista inmutable de un requisito de certificación individual asociado a un puesto.
 * Incluye la bandera {@code certificationActive} para visibilizar si la certificación
 * sigue activa en el catálogo o ha sido desactivada administrativamente.
 */
public record PositionRequirementItemView(
        UUID certificationId,
        String certificationCode,
        String certificationName,
        boolean certificationActive,
        Instant assignedAt
) {
    public PositionRequirementItemView {
        Objects.requireNonNull(certificationId, "certificationId no puede ser nulo");
        Objects.requireNonNull(certificationCode, "certificationCode no puede ser nulo");
        Objects.requireNonNull(certificationName, "certificationName no puede ser nulo");
        Objects.requireNonNull(assignedAt, "assignedAt no puede ser nulo");
    }
}
