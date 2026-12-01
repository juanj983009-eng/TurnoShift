package com.turnoshift.certification.domain;

import java.util.UUID;

public class CertificationNotFoundException extends RuntimeException {
    private final UUID certificationId;

    public CertificationNotFoundException(UUID certificationId) {
        super("Certificación no encontrada con id: " + certificationId);
        this.certificationId = certificationId;
    }

    public UUID getCertificationId() {
        return certificationId;
    }
}
