package com.turnoshift.team.application;

import com.turnoshift.identity.application.IssueInitialSetupToken;
import com.turnoshift.identity.domain.InitialSetupTokenEmission;
import com.turnoshift.operator.infrastructure.InitialSetupProperties;
import com.turnoshift.team.domain.AccountNotFoundException;
import com.turnoshift.team.domain.EmployeeInactiveException;
import com.turnoshift.team.domain.EmployeeNotFoundException;
import com.turnoshift.team.domain.EmployeeUserAccount;
import com.turnoshift.team.domain.EmployeeUserAccountRepository;
import com.turnoshift.team.domain.PasswordAlreadySetException;
import com.turnoshift.team.domain.UserInactiveException;
import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso transaccional para la reemisión segura del enlace de activación inicial (INITIAL_SETUP)
 * de un colaborador con cuenta pendiente.
 * Revoca automáticamente cualquier enlace no consumido anterior.
 */
@Service
public class ReissueEmployeeUserAccountLinkUseCase {

    private final EmployeeUserAccountRepository repository;
    private final IssueInitialSetupToken issueInitialSetupToken;
    private final InitialSetupProperties initialSetupProperties;

    public ReissueEmployeeUserAccountLinkUseCase(
            EmployeeUserAccountRepository repository,
            IssueInitialSetupToken issueInitialSetupToken,
            InitialSetupProperties initialSetupProperties
    ) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
        this.issueInitialSetupToken = Objects.requireNonNull(issueInitialSetupToken, "issueInitialSetupToken no puede ser nulo");
        this.initialSetupProperties = Objects.requireNonNull(initialSetupProperties, "initialSetupProperties no puede ser nulo");
    }

    public EmployeeUserAccountEmission execute(UUID organizationId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        // 1. Validar que el colaborador exista en la organización
        EmployeeUserAccountRepository.EmployeeTarget employee = repository.findEmployeeTarget(organizationId, employeeId)
                .orElseThrow(() -> new EmployeeNotFoundException(employeeId));

        if (!employee.isActive()) {
            throw new EmployeeInactiveException("No es posible reemitir un enlace de acceso para un colaborador inactivo.");
        }

        // 2. Validar que la cuenta de usuario exista
        EmployeeUserAccount account = repository.findByEmployeeId(organizationId, employeeId)
                .orElseThrow(() -> new AccountNotFoundException("El colaborador no tiene una cuenta de acceso creada en la organización."));

        // 3. Validar que no tenga ya contraseña configurada
        if (account.hasPasswordSet()) {
            throw new PasswordAlreadySetException("La cuenta del colaborador ya fue activada y tiene contraseña configurada.");
        }

        // 4. Validar que la cuenta esté activa
        if (!account.isActive()) {
            throw new UserInactiveException("La cuenta de acceso del colaborador se encuentra inactiva.");
        }

        // 5. Emitir nuevo token INITIAL_SETUP (revoca automáticamente previos en BD)
        InitialSetupTokenEmission emission = issueInitialSetupToken.issue(organizationId, account.userId())
                .orElseThrow(() -> new IllegalStateException("Fallo al reemitir el token de activación inicial."));

        String setupLink = initialSetupProperties.getInitialSetupBaseUrl() + "#token=" + emission.rawToken();

        return new EmployeeUserAccountEmission(
                account.userId(),
                employeeId,
                account.email(),
                employee.displayName(),
                account.roleCode(),
                setupLink,
                emission.expiresAt()
        );
    }
}
