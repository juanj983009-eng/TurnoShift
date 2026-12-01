package com.turnoshift.assisted.domain;

/**
 * Excepción lanzada cuando la propuesta de asignación asistida recalculada en caliente
 * bajo el candado difiere de la huella de previsualización enviada por el cliente (HTTP 409 Conflict).
 */
public class ProposalFingerprintMismatchException extends RuntimeException {

    private final String expectedFingerprint;
    private final String actualFingerprint;

    public ProposalFingerprintMismatchException(String message, String expectedFingerprint, String actualFingerprint) {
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
