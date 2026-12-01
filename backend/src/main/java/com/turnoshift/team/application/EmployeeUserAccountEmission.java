package com.turnoshift.team.application;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Representación inmutable del resultado de la emisión de credenciales de acceso inicial.
 *
 * <p>El secreto o enlace en texto plano solo existe temporalmente en memoria para su entrega
 * al llamador y nunca se expone en logs ni se persiste en tablas no autorizadas.
 */
public record EmployeeUserAccountEmission(
        UUID userId,
        UUID employeeId,
        String email,
        String displayName,
        String role,
        String setupLink,
        Instant expiresAt
) {
    public EmployeeUserAccountEmission {
        Objects.requireNonNull(userId, "userId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(email, "email no puede ser nulo");
        Objects.requireNonNull(displayName, "displayName no puede ser nulo");
        Objects.requireNonNull(role, "role no puede ser nulo");
        Objects.requireNonNull(setupLink, "setupLink no puede ser nulo");
        Objects.requireNonNull(expiresAt, "expiresAt no puede ser nulo");
    }

    public EmployeeUserAccountEmission(
            UUID userId,
            UUID employeeId,
            String email,
            String role,
            String setupLink,
            Instant expiresAt
    ) {
        this(userId, employeeId, email, "colaborador", role, setupLink, expiresAt);
    }

    @Override
    public String toString() {
        // Redactar el enlace en toString() para prevenir fugas accidentales en logs
        return "EmployeeUserAccountEmission[userId=" + userId + ", employeeId=" + employeeId + ", email=" + email + ", role=" + role + ", setupLink=[PROTECTED], expiresAt=" + expiresAt + "]";
    }
}
