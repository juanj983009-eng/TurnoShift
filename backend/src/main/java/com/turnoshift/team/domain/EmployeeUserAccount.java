package com.turnoshift.team.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Representación de dominio de la cuenta de acceso empresarial (app_users)
 * vinculada a un colaborador específico de una organización.
 */
public record EmployeeUserAccount(
        UUID userId,
        UUID organizationId,
        UUID employeeId,
        String email,
        String normalizedEmail,
        String roleCode,
        boolean isActive,
        boolean hasPasswordSet,
        long lockVersion,
        Instant createdAt,
        Instant updatedAt
) {
    public EmployeeUserAccount {
        Objects.requireNonNull(userId, "userId no puede ser nulo");
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(email, "email no puede ser nulo");
        Objects.requireNonNull(normalizedEmail, "normalizedEmail no puede ser nulo");
        Objects.requireNonNull(roleCode, "roleCode no puede ser nulo");
        Objects.requireNonNull(createdAt, "createdAt no puede ser nulo");
        Objects.requireNonNull(updatedAt, "updatedAt no puede ser nulo");
    }
}
