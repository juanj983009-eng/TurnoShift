package com.turnoshift.certification.domain;

import java.util.UUID;

public class CertificationOptimisticLockException extends RuntimeException {
    private final UUID certificationId;
    private final long expectedLockVersion;

    public CertificationOptimisticLockException(UUID certificationId, long expectedLockVersion) {
        super("Conflicto de concurrencia optimista al actualizar la certificación " + certificationId +
                ". Versión esperada: " + expectedLockVersion);
        this.certificationId = certificationId;
        this.expectedLockVersion = expectedLockVersion;
    }

    public UUID getCertificationId() {
        return certificationId;
    }

    public long getExpectedLockVersion() {
        return expectedLockVersion;
    }
}
