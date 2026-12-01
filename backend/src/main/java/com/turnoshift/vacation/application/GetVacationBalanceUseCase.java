package com.turnoshift.vacation.application;

import com.turnoshift.vacation.domain.EmployeeVacationBalance;
import com.turnoshift.vacation.domain.EmployeeVacationBalanceRepository;
import com.turnoshift.vacation.domain.exceptions.VacationBalanceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Caso de uso: Consulta de saldo de vacaciones por colaborador y período anual.
 */
@Service
@Transactional(readOnly = true)
public class GetVacationBalanceUseCase {

    private final EmployeeVacationBalanceRepository balanceRepository;

    public GetVacationBalanceUseCase(EmployeeVacationBalanceRepository balanceRepository) {
        this.balanceRepository = Objects.requireNonNull(balanceRepository, "balanceRepository no puede ser nulo");
    }

    public EmployeeVacationBalance execute(UUID organizationId, UUID employeeId, int periodYear) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        return balanceRepository.findByEmployeeAndYear(organizationId, employeeId, periodYear)
                .orElseThrow(() -> new VacationBalanceNotFoundException(
                        String.format("No existe una bolsa de vacaciones para el colaborador %s y el año %d.", employeeId, periodYear)
                ));
    }

    public Optional<EmployeeVacationBalance> findOptional(UUID organizationId, UUID employeeId, int periodYear) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        return balanceRepository.findByEmployeeAndYear(organizationId, employeeId, periodYear);
    }
}
