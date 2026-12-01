package com.turnoshift.certification.application;

import com.turnoshift.certification.domain.EmployeeCertificationRepository;
import com.turnoshift.certification.infrastructure.security.EmployeeMultisiteAccessValidator;
import com.turnoshift.team.domain.EmployeeNotFoundException;
import com.turnoshift.team.domain.EmployeeRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso para consultar el historial completo de acreditaciones de un colaborador.
 *
 * <p>Aplica RBAC estricto:
 * <ul>
 *   <li>ADMINISTRADOR: acceso a cualquier colaborador de la organización.</li>
 *   <li>SUPERVISOR: acceso restringido a colaboradores dentro de su alcance multisede.
 *       Si el colaborador no pertenece a sus sedes asignadas, responde 404 para no divulgar
 *       la existencia de personal en sedes ajenas.</li>
 *   <li>COLABORADOR: acceso permitido únicamente a sus propias acreditaciones.</li>
 * </ul>
 */
@Service
public class GetEmployeeCertificationsUseCase {

    private final EmployeeRepository employeeRepository;
    private final EmployeeCertificationRepository employeeCertificationRepository;
    private final EmployeeMultisiteAccessValidator multisiteAccessValidator;

    public GetEmployeeCertificationsUseCase(
            EmployeeRepository employeeRepository,
            EmployeeCertificationRepository employeeCertificationRepository,
            EmployeeMultisiteAccessValidator multisiteAccessValidator
    ) {
        this.employeeRepository = Objects.requireNonNull(employeeRepository, "employeeRepository no puede ser nulo");
        this.employeeCertificationRepository = Objects.requireNonNull(employeeCertificationRepository, "employeeCertificationRepository no puede ser nulo");
        this.multisiteAccessValidator = Objects.requireNonNull(multisiteAccessValidator, "multisiteAccessValidator no puede ser nulo");
    }

    public List<EmployeeCertificationView> execute(
            UUID organizationId,
            UUID employeeId,
            UUID requestingUserId,
            String requestingUserRole,
            UUID requestingUserEmployeeId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(requestingUserId, "requestingUserId no puede ser nulo");
        Objects.requireNonNull(requestingUserRole, "requestingUserRole no puede ser nulo");

        // 1. Verificación de permisos según rol
        if ("ROLE_ADMINISTRADOR".equals(requestingUserRole) || "ADMINISTRADOR".equals(requestingUserRole)) {
            // Administrador: verifica existencia en su organización
            employeeRepository.findById(organizationId, employeeId)
                    .orElseThrow(() -> new EmployeeNotFoundException(employeeId));
        } else if ("ROLE_SUPERVISOR".equals(requestingUserRole) || "SUPERVISOR".equals(requestingUserRole)) {
            // Supervisor: verifica alcance multisede (si no está en alcance, 404)
            boolean inScope = multisiteAccessValidator.isEmployeeInSupervisorScope(organizationId, requestingUserId, employeeId);
            if (!inScope) {
                throw new EmployeeNotFoundException(employeeId);
            }
        } else if ("ROLE_COLABORADOR".equals(requestingUserRole) || "COLABORADOR".equals(requestingUserRole)) {
            // Colaborador: solo puede consultar sus propias acreditaciones
            if (requestingUserEmployeeId == null || !requestingUserEmployeeId.equals(employeeId)) {
                throw new AccessDeniedException("No tiene permisos para consultar acreditaciones de otro colaborador.");
            }
            employeeRepository.findById(organizationId, employeeId)
                    .orElseThrow(() -> new EmployeeNotFoundException(employeeId));
        } else {
            throw new AccessDeniedException("Rol no autorizado.");
        }

        // 2. Consulta de acreditaciones enriquecidas
        return employeeCertificationRepository.findViewsByEmployeeId(organizationId, employeeId);
    }
}
