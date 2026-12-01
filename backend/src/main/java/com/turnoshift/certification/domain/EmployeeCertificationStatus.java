package com.turnoshift.certification.domain;

/**
 * Estado administrativo de una acreditación de certificación.
 * Distingue entre acreditaciones legítimas (ACTIVE) y expresamente anuladas (REVOKED).
 * La vigencia temporal se evalúa de forma independiente en función de las fechas de validez.
 */
public enum EmployeeCertificationStatus {
    ACTIVE,
    REVOKED
}
