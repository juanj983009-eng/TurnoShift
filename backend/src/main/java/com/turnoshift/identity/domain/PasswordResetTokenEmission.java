package com.turnoshift.identity.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Token temporal de recuperación, conservado solo en memoria para entregar el enlace. */
public record PasswordResetTokenEmission(UUID organizationId, UUID userId, String rawToken, Instant expiresAt) {
    public PasswordResetTokenEmission {
        Objects.requireNonNull(organizationId);
        Objects.requireNonNull(userId);
        Objects.requireNonNull(rawToken);
        Objects.requireNonNull(expiresAt);
    }

    @Override
    public String toString() {
        return "PasswordResetTokenEmission[organizationId=[PROTECTED], userId=[PROTECTED], rawToken=[PROTECTED], expiresAt=" + expiresAt + "]";
    }
}
