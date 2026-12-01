package com.turnoshift.swap.domain;

/**
 * Excepción lanzada cuando un usuario intenta aprobar o revisar como supervisor una solicitud
 * de intercambio en la que participa personalmente como solicitante o destinatario (RN-039).
 */
public class SwapSelfApprovalException extends SwapDomainException {
    public SwapSelfApprovalException(String message) {
        super(message);
    }
}
