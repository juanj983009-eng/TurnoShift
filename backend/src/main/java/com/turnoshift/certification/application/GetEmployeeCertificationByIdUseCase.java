package com.turnoshift.certification.application;

import com.turnoshift.certification.domain.EmployeeCertificationNotFoundException;
import com.turnoshift.certification.domain.EmployeeCertificationRepository;
import com.turnoshift.certification.infrastructure.security.EmployeeMultisiteAccessValidator;
import com.turnoshift.team.domain.EmployeeNotFoundException;
import com.turnoshift.team.domain.EmployeeRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso para consultar una acreditación específica por ID.
 *
 * <p>Aplica las mismas restricciones de RBAC y alcance multisede que la consulta por lista.
 */
@Service
public class GetEmployeeCertificationByIdUseCase {

    private final EmployeeRepository employeeRepository;
    private final EmployeeCertificationRepository employeeCertificationRepository;
    private final EmployeeMultisiteAccessValidator multisiteAccessValidator;

    public GetEmployeeCertificationByIdUseCase(
            EmployeeRepository employeeRepository,
            EmployeeCertificationRepository employeeCertificationRepository,
            EmployeeMultisiteAccessValidator multisiteAccessValidator
    ) {
        this.employeeRepository = Objects.requireNonNull(employeeRepository, "employeeRepository no puede ser nulo");
        this.employeeCertificationRepository = Objects.requireNonNull(employeeCertificationRepository, "employeeCertificationRepository no puede ser nulo");
        this.multisiteAccessValidator = Objects.requireNonNull(multisiteAccessValidator, "multisiteAccessValidator no puede ser nulo");
    }

    public EmployeeCertificationView execute(
            UUID organizationId,
            UUID employeeId,
            UUID accreditationId,
            UUID requestingUserId,
            String requestingUserRole,
            UUID requestingUserEmployeeId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(accreditationId, "accreditationId no puede ser nulo");
        Objects.requireNonNull(requestingUserId, "requestingUserId no puede ser nulo");
        Objects.requireNonNull(requestingUserRole, "requestingUserRole no puede ser nulo");

        // 1. Verificación de permisos según rol
        if ("ROLE_ADMINISTRADOR".equals(requestingUserRole) || "ADMINISTRADOR".equals(requestingUserRole)) {
            employeeRepository.findById(organizationId, employeeId)
                    .orElseThrow(() -> new EmployeeNotFoundException(employeeId));
        } else if ("ROLE_SUPERVISOR".equals(requestingUserRole) || "SUPERVISOR".equals(requestingUserRole)) {
            boolean inScope = multisiteAccessValidator.isEmployeeInSupervisorScope(organizationId, requestingUserId, employeeId);
            if (!inScope) {
                throw new EmployeeNotFoundException(employeeId);
            }
        } else if ("ROLE_COLABORADOR".equals(requestingUserRole) || "COLABORADOR".equals(requestingUserRole)) {
            if (requestingUserEmployeeId == null || !requestingUserEmployeeId.equals(employeeId)) {
                throw new AccessDeniedException("No tiene permisos para consultar acreditaciones de otro colaborador.");
            }
            employeeRepository.findById(organizationId, employeeId)
                    .orElseThrow(() -> new EmployeeNotFoundException(employeeId));
        } else {
            throw new AccessDeniedException("Rol no autorizado.");
        }

        // 2. Consulta de acreditación enriquecida
        return employeeCertificationRepository.findViewByIdEnriched(organizationId, employeeId, accreditationId)
                .orElseThrow(() -> new EmployeeCertificationNotFoundException(accreditationId));
    }
}
