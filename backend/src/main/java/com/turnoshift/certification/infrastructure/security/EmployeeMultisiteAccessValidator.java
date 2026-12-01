package com.turnoshift.certification.infrastructure.security;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.UUID;

/**
 * Validador de control de acceso RBAC y alcance multisede para supervisores.
 *
 * <p>En consonancia con el Documento 37 y el Documento 38 (§7.2), un usuario con rol SUPERVISOR
 * únicamente puede acceder a información de colaboradores cuya sede principal pertenezca a sus
 * sedes asignadas ({@code supervisor_site_scopes}) o que cuenten con una autorización de servicio
 * ({@code employee_site_authorizations}) en alguna de dichas sedes.
 */
@Component
public class EmployeeMultisiteAccessValidator {

    private final JdbcTemplate jdbcTemplate;

    public EmployeeMultisiteAccessValidator(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
    }

    /**
     * Verifica si el colaborador está dentro del alcance operativo multisede del supervisor.
     *
     * @param organizationId organización del usuario
     * @param supervisorUserId ID de usuario del supervisor
     * @param employeeId ID del colaborador a verificar
     * @return true si el colaborador está dentro del alcance del supervisor; false en caso contrario
     */
    public boolean isEmployeeInSupervisorScope(UUID organizationId, UUID supervisorUserId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(supervisorUserId, "supervisorUserId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        String sql = """
                SELECT COUNT(*)
                FROM employees e
                WHERE e.organization_id = ?
                  AND e.id = ?
                  AND (
                      e.site_id IN (
                          SELECT s.site_id
                          FROM supervisor_site_scopes s
                          WHERE s.organization_id = ? AND s.user_id = ?
                      )
                      OR EXISTS (
                          SELECT 1
                          FROM employee_site_authorizations esa
                          INNER JOIN supervisor_site_scopes s
                             ON esa.organization_id = s.organization_id
                            AND esa.site_id = s.site_id
                          WHERE esa.organization_id = ?
                            AND esa.employee_id = e.id
                            AND s.user_id = ?
                      )
                  );
                """;

        try {
            Integer count = jdbcTemplate.queryForObject(
                    sql,
                    Integer.class,
                    organizationId,
                    employeeId,
                    organizationId,
                    supervisorUserId,
                    organizationId,
                    supervisorUserId
            );
            return count != null && count > 0;
        } catch (DataAccessException e) {
            return false;
        }
    }
}
