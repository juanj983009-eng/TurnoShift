package com.turnoshift.organization.domain;

import java.util.UUID;

public class SiteNotFoundException extends RuntimeException {
    public SiteNotFoundException(UUID siteId) {
        super("Sede no encontrada: " + siteId);
    }
}
