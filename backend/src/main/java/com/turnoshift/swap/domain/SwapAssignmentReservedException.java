package com.turnoshift.swap.domain;

import java.util.UUID;

/**
 * Excepción lanzada cuando una de las asignaciones solicitadas ya está reservada
 * en otra solicitud de intercambio pendiente (RN-037).
 */
public class SwapAssignmentReservedException extends SwapDomainException {
    private final UUID assignmentId;

    public SwapAssignmentReservedException(UUID assignmentId) {
        super("La asignación " + assignmentId + " ya se encuentra reservada en otra solicitud de intercambio pendiente");
        this.assignmentId = assignmentId;
    }

    public UUID getAssignmentId() {
        return assignmentId;
    }
}
