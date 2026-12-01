package com.turnoshift.openshift.domain;

/**
 * Estados del ciclo de vida de una postulación a un turno abierto.
 */
public enum OpenShiftClaimStatus {
    PENDIENTE,
    APROBADA,
    RECHAZADA,
    CANCELADA,
    DESCARTADA
}
