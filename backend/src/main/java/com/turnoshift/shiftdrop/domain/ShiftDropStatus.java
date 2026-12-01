package com.turnoshift.shiftdrop.domain;

/**
 * Estados del ciclo de vida de una solicitud de cesión unilateral a la bolsa de cobertura.
 * Conforme a V41 y Documento 41.
 */
public enum ShiftDropStatus {

    DISPONIBLE_EN_BOLSA,
    APROBADA,
    RECHAZADA,
    RETIRADA,
    VENCIDA;

    public boolean isPending() {
        return this == DISPONIBLE_EN_BOLSA;
    }

    public boolean isTerminal() {
        return this != DISPONIBLE_EN_BOLSA;
    }
}
