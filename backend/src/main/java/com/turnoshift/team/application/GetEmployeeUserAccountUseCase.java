package com.turnoshift.team.application;

import com.turnoshift.team.domain.EmployeeNotFoundException;
import com.turnoshift.team.domain.EmployeeUserAccount;
import com.turnoshift.team.domain.EmployeeUserAccountRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Caso de uso para consultar el estado de la cuenta de usuario vinculada a un colaborador.
 */
@Service
public class GetEmployeeUserAccountUseCase {

    private final EmployeeUserAccountRepository repository;

    public GetEmployeeUserAccountUseCase(EmployeeUserAccountRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public EmployeeUserAccountSummary execute(UUID organizationId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        // 1. Validar que el colaborador exista en la organización
        repository.findEmployeeTarget(organizationId, employeeId)
                .orElseThrow(() -> new EmployeeNotFoundException(employeeId));

        // 2. Consultar cuenta vinculada si existe
        Optional<EmployeeUserAccount> accountOpt = repository.findByEmployeeId(organizationId, employeeId);
        if (accountOpt.isEmpty()) {
            return EmployeeUserAccountSummary.notCreated(employeeId);
        }

        return EmployeeUserAccountSummary.of(accountOpt.get());
    }
}
