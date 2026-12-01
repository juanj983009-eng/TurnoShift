package com.turnoshift.swap.domain;

/**
 * Excepción lanzada cuando una condición necesaria para el intercambio ha cambiado
 * (por ejemplo, el turno original fue sustituido o cancelado en una publicación posterior) (RN-045).
 */
public class SwapInvalidatedException extends SwapDomainException {
    public SwapInvalidatedException(String message) {
        super(message);
    }
}
