package com.turnoshift.assisted.domain;

import com.turnoshift.schedule.domain.validation.ValidationBlockingError;

import java.util.List;

/**
 * Excepción lanzada cuando la propuesta de asignación asistida contiene errores bloqueantes
 * de validación normativa y no puede ser aplicada (HTTP 409 Conflict).
 */
public class AssistedAssignmentBlockedException extends RuntimeException {

    private final List<ValidationBlockingError> blockingErrors;

    public AssistedAssignmentBlockedException(String message, List<ValidationBlockingError> blockingErrors) {
        super(message);
        this.blockingErrors = blockingErrors == null ? List.of() : List.copyOf(blockingErrors);
    }

    public List<ValidationBlockingError> getBlockingErrors() {
        return blockingErrors;
    }
}
