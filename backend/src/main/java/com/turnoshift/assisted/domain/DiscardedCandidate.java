package com.turnoshift.assisted.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * Registro de un candidato evaluado y descartado para una vacante de dotación,
 * con su motivo formal de descarte normativo y detalle explicativo para auditoría.
 */
public record DiscardedCandidate(
        UUID employeeId,
        String displayName,
        DiscardReason reason,
        String detail
) {
    public DiscardedCandidate {
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(displayName, "displayName no puede ser nulo");
        Objects.requireNonNull(reason, "reason no puede ser nulo");
        Objects.requireNonNull(detail, "detail no puede ser nulo");
    }
}
