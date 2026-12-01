package com.turnoshift.rotation.domain;

import com.turnoshift.schedule.domain.validation.ValidationBlockingError;

import java.util.List;

/**
 * Excepción lanzada cuando la propuesta de proyección recalculada en caliente bajo el candado
 * operativo contiene errores bloqueantes de validación (HTTP 409 Conflict).
 */
public class RotationProjectionBlockedException extends RotationDomainException {

    private final List<ValidationBlockingError> blockingErrors;

    public RotationProjectionBlockedException(String message, List<ValidationBlockingError> blockingErrors) {
        super(message);
        this.blockingErrors = blockingErrors == null ? List.of() : List.copyOf(blockingErrors);
    }

    public List<ValidationBlockingError> getBlockingErrors() {
        return blockingErrors;
    }
}
