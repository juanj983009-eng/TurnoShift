package com.turnoshift.organization.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Vista de autorización de sede asignada a un colaborador.
 */
public record EmployeeSiteAuthorizationItem(
        UUID siteId,
        String siteCode,
        String siteName,
        boolean isPrimary,
        boolean isActive,
        boolean isHomeSite,
        Instant authorizedAt
) {
    public EmployeeSiteAuthorizationItem {
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(siteCode, "siteCode no puede ser nulo");
        Objects.requireNonNull(siteName, "siteName no puede ser nulo");
        Objects.requireNonNull(authorizedAt, "authorizedAt no puede ser nulo");
    }
}
