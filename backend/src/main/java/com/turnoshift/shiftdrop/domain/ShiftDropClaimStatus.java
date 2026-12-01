package com.turnoshift.shiftdrop.domain;

/**
 * Estados de la postulación voluntaria de un colaborador a una cesión en bolsa.
 * Conforme a V41 y Documento 41.
 */
public enum ShiftDropClaimStatus {

    PENDIENTE,
    APROBADA,
    RECHAZADA,
    DESCARTADA,
    CANCELADA;

    public boolean isPending() {
        return this == PENDIENTE;
    }

    public boolean isTerminal() {
        return this != PENDIENTE;
    }
}
