package com.turnoshift.swap.domain;

/**
 * Excepción lanzada cuando la solicitud de intercambio ha vencido debido a que uno
 * de los turnos ya ha comenzado (RN-047).
 */
public class SwapExpiredException extends SwapDomainException {
    public SwapExpiredException(String message) {
        super(message);
    }
}
