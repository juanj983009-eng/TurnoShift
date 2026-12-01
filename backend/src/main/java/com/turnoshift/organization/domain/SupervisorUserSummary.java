package com.turnoshift.organization.domain;

import java.util.UUID;

/**
 * Resumen de un usuario activo con rol SUPERVISOR dentro de una organización.
 */
public record SupervisorUserSummary(
        UUID userId,
        String displayName,
        String email
) {
}
