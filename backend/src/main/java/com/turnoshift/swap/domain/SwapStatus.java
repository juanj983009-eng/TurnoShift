package com.turnoshift.swap.domain;

/**
 * Estados del ciclo de vida de una solicitud de intercambio de turnos (I4 / MVP-07).
 * Conforme a Documento 04 (§12) y Documento 07 (§8).
 */
public enum SwapStatus {
    PENDIENTE_COMPANERO,
    PENDIENTE_SUPERVISOR,
    APROBADA,
    RECHAZADA,
    CANCELADA,
    VENCIDA,
    INVALIDADA;

    public boolean isPending() {
        return this == PENDIENTE_COMPANERO || this == PENDIENTE_SUPERVISOR;
    }

    public boolean isTerminal() {
        return !isPending();
    }
}
