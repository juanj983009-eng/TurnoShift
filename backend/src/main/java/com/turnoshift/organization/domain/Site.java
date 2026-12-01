package com.turnoshift.organization.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Entidad inmutable de dominio que representa una sede perteneciente a una organización.
 */
public record Site(
        UUID id,
        UUID organizationId,
        String code,
        String name,
        boolean isActive,
        boolean isPrimary,
        long lockVersion,
        Instant createdAt,
        Instant updatedAt
) {
    public Site {
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(code, "code no puede ser nulo");
        Objects.requireNonNull(name, "name no puede ser nulo");
        if (lockVersion < 0) {
            throw new IllegalArgumentException("lockVersion no puede ser negativo");
        }
    }
}
