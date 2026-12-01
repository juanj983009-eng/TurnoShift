package com.turnoshift.organization.domain;

import java.util.UUID;

/**
 * Excepción lanzada cuando se intenta realizar operaciones de planificación en una sede secundaria
 * antes de habilitar la validación cross-site de descansos y compromisos oficiales (Entrega 1.4).
 * Mapea a HTTP 409 SECONDARY_SITE_PLANNING_LOCKED.
 */
public class SecondarySitePlanningLockedException extends RuntimeException {

    private final UUID siteId;
    private final String siteName;

    public SecondarySitePlanningLockedException(UUID siteId, String siteName) {
        super("La planificación en sedes secundarias se encuentra bloqueada hasta completar la validación entre sedes (Entrega 1.4). Sede: " + siteName);
        this.siteId = siteId;
        this.siteName = siteName;
    }

    public UUID siteId() {
        return siteId;
    }

    public String siteName() {
        return siteName;
    }
}
