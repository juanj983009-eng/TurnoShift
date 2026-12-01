package com.turnoshift.schedule.domain.ports;

import com.turnoshift.schedule.domain.ScheduleDomainException;
import com.turnoshift.schedule.domain.validation.ValidationBlockingError;

import java.util.Collections;
import java.util.List;

/**
 * Excepción lanzada cuando la publicación se bloquea debido a la presencia de errores operativos (HTTP 409).
 */
public class PublicationBlockedByErrorsException extends ScheduleDomainException {

    private final List<ValidationBlockingError> blockingErrors;

    public PublicationBlockedByErrorsException(String message, List<ValidationBlockingError> blockingErrors) {
        super(message);
        this.blockingErrors = blockingErrors == null ? List.of() : List.copyOf(blockingErrors);
    }

    public List<ValidationBlockingError> getBlockingErrors() {
        return Collections.unmodifiableList(blockingErrors);
    }
}
