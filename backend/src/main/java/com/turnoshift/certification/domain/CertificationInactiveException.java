package com.turnoshift.certification.domain;

import java.util.UUID;

/**
 * Excepción lanzada cuando se intenta asignar como requisito una certificación
 * que se encuentra inactiva en el catálogo corporativo.
 */
public class CertificationInactiveException extends RuntimeException {
    private final UUID certificationId;
    private final String code;

    public CertificationInactiveException(UUID certificationId, String code) {
        super("No se puede exigir la certificación inactiva: " + code);
        this.certificationId = certificationId;
        this.code = code;
    }

    public UUID getCertificationId() {
        return certificationId;
    }

    public String getCode() {
        return code;
    }
}
