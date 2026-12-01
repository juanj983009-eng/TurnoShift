package com.turnoshift.organization.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Vista de alcance de sede asignada a un supervisor.
 */
public record SupervisorSiteScopeItem(
        UUID siteId,
        String siteCode,
        String siteName,
        boolean isPrimary,
        boolean isActive,
        Instant assignedAt
) {
    public SupervisorSiteScopeItem {
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(siteCode, "siteCode no puede ser nulo");
        Objects.requireNonNull(siteName, "siteName no puede ser nulo");
        Objects.requireNonNull(assignedAt, "assignedAt no puede ser nulo");
    }
}
