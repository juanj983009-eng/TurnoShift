package com.turnoshift.team.domain;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Puerto de persistencia para la gestión del estado de cuentas de usuario (app_users)
 * asociadas a colaboradores en el contexto de una organización.
 */
public interface EmployeeUserAccountRepository {

    record EmployeeTarget(
            UUID id,
            UUID organizationId,
            String code,
            String displayName,
            boolean isActive,
            long lockVersion
    ) {}

    /**
     * Consulta un colaborador por organización y UUID con bloqueo pesimista UPDLOCK, HOLDLOCK.
     */
    Optional<EmployeeTarget> findEmployeeTarget(UUID organizationId, UUID employeeId);

    /**
     * Consulta la cuenta vinculada al colaborador en la organización.
     */
    Optional<EmployeeUserAccount> findByEmployeeId(UUID organizationId, UUID employeeId);

    /**
     * Verifica si el correo normalizado ya está en uso dentro de la organización.
     */
    boolean existsByNormalizedEmail(UUID organizationId, String normalizedEmail);

    /**
     * Inserta la fila inicial en app_users para el colaborador con password_hash = NULL.
     */
    EmployeeUserAccount createAccount(
            UUID organizationId,
            UUID employeeId,
            String email,
            String normalizedEmail,
            String displayName,
            String roleCode,
            Instant now
    );
}
