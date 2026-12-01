package com.turnoshift.attendance.domain.exceptions;

/**
 * Excepción lanzada cuando se intenta finalizar una pausa que ya se encuentra cerrada
 * o cuando no existe una pausa abierta en la jornada indicada.
 */
public class NoOpenBreakException extends RuntimeException {
    public NoOpenBreakException(String message) {
        super(message);
    }
}
