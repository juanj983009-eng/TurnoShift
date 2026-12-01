package com.turnoshift.certification.domain;

import java.util.UUID;

public class EmployeeCertificationOptimisticLockException extends RuntimeException {
    private final UUID employeeCertificationId;
    private final long expectedLockVersion;

    public EmployeeCertificationOptimisticLockException(UUID employeeCertificationId, long expectedLockVersion) {
        super("Conflicto de concurrencia optimista al actualizar la acreditación " + employeeCertificationId +
                ". Versión esperada: " + expectedLockVersion);
        this.employeeCertificationId = employeeCertificationId;
        this.expectedLockVersion = expectedLockVersion;
    }

    public UUID getEmployeeCertificationId() {
        return employeeCertificationId;
    }

    public long getExpectedLockVersion() {
        return expectedLockVersion;
    }
}
