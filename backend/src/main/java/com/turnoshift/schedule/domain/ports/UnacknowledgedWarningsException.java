package com.turnoshift.schedule.domain.ports;

import com.turnoshift.schedule.domain.ScheduleDomainException;
import com.turnoshift.schedule.domain.validation.ValidationWarning;

import java.util.Collections;
import java.util.List;

/**
 * Excepción lanzada cuando existen advertencias operativas que no han sido reconocidas explícitamente (DEC-04, HTTP 409).
 */
public class UnacknowledgedWarningsException extends ScheduleDomainException {

    private final List<ValidationWarning> unacknowledgedWarnings;

    public UnacknowledgedWarningsException(String message, List<ValidationWarning> unacknowledgedWarnings) {
        super(message);
        this.unacknowledgedWarnings = unacknowledgedWarnings == null ? List.of() : List.copyOf(unacknowledgedWarnings);
    }

    public List<ValidationWarning> getUnacknowledgedWarnings() {
        return Collections.unmodifiableList(unacknowledgedWarnings);
    }
}
