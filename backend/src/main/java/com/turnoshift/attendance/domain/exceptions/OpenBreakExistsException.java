package com.turnoshift.attendance.domain.exceptions;

import java.time.Instant;
import java.util.UUID;

/**
 * Excepción lanzada cuando ya existe una pausa abierta en la jornada y se intenta abrir otra,
 * o cuando se intenta registrar salida sin antes haber finalizado la pausa activa.
 */
public class OpenBreakExistsException extends RuntimeException {

    private final UUID openBreakId;
    private final String openBreakType;
    private final Instant openBreakInAt;
    private final Long openBreakLockVersion;

    public OpenBreakExistsException(String message) {
        this(message, null, null, null, null);
    }

    public OpenBreakExistsException(
            String message,
            UUID openBreakId,
            String openBreakType,
            Instant openBreakInAt,
            Long openBreakLockVersion
    ) {
        super(message);
        this.openBreakId = openBreakId;
        this.openBreakType = openBreakType;
        this.openBreakInAt = openBreakInAt;
        this.openBreakLockVersion = openBreakLockVersion;
    }

    public UUID getOpenBreakId() {
        return openBreakId;
    }

    public String getOpenBreakType() {
        return openBreakType;
    }

    public Instant getOpenBreakInAt() {
        return openBreakInAt;
    }

    public Long getOpenBreakLockVersion() {
        return openBreakLockVersion;
    }
}
