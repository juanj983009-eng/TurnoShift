package com.turnoshift.vacation.application;

import com.turnoshift.vacation.domain.VacationBalanceTransaction;
import com.turnoshift.vacation.domain.VacationBalanceTransactionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso: Consulta de transacciones históricas en el libro mayor de vacaciones.
 */
@Service
@Transactional(readOnly = true)
public class GetVacationLedgerUseCase {

    private final VacationBalanceTransactionRepository transactionRepository;

    public GetVacationLedgerUseCase(VacationBalanceTransactionRepository transactionRepository) {
        this.transactionRepository = Objects.requireNonNull(transactionRepository, "transactionRepository no puede ser nulo");
    }

    public List<VacationBalanceTransaction> listByEmployeeAndYear(UUID organizationId, UUID employeeId, int periodYear) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        return transactionRepository.findByEmployeeAndYear(organizationId, employeeId, periodYear);
    }
}
