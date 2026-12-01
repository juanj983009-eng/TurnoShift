package com.turnoshift.schedule.domain.ports;

import com.turnoshift.schedule.domain.ScheduleDomainException;

/**
 * Excepción lanzada cuando la huella de validación recalculada en caliente difiere de la huella esperada enviada por el cliente (HTTP 409).
 */
public class ValidationFingerprintMismatchException extends ScheduleDomainException {

    private final String expectedFingerprint;
    private final String actualFingerprint;

    public ValidationFingerprintMismatchException(String message, String expectedFingerprint, String actualFingerprint) {
        super(message);
        this.expectedFingerprint = expectedFingerprint;
        this.actualFingerprint = actualFingerprint;
    }

    public String getExpectedFingerprint() {
        return expectedFingerprint;
    }

    public String getActualFingerprint() {
        return actualFingerprint;
    }
}
