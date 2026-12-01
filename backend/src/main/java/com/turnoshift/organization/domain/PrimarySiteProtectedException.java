package com.turnoshift.organization.domain;

import java.util.UUID;

public class PrimarySiteProtectedException extends RuntimeException {
    public PrimarySiteProtectedException(UUID siteId) {
        super("La sede principal no puede ser desactivada ni sustituida: " + siteId);
    }
}
