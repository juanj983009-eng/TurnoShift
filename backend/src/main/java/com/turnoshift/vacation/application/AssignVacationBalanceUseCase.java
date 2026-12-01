package com.turnoshift.vacation.application;

import com.turnoshift.unavailability.domain.EmployeeValidationPort;
import com.turnoshift.unavailability.domain.exceptions.EmployeeNotFoundException;
import com.turnoshift.vacation.domain.EmployeeVacationBalance;
import com.turnoshift.vacation.domain.EmployeeVacationBalanceRepository;
import com.turnoshift.vacation.domain.VacationBalanceTransaction;
import com.turnoshift.vacation.domain.VacationBalanceTransactionRepository;
import com.turnoshift.vacation.domain.VacationTransactionType;
import com.turnoshift.vacation.domain.exceptions.DuplicateVacationBalanceException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso: Asignación de bolsa de saldo anual de vacaciones para un colaborador.
 */
@Service
@Transactional
public class AssignVacationBalanceUseCase {

    private final EmployeeVacationBalanceRepository balanceRepository;
    private final VacationBalanceTransactionRepository transactionRepository;
    private final EmployeeValidationPort employeeValidationPort;
    private final Clock clock;

    public AssignVacationBalanceUseCase(
            EmployeeVacationBalanceRepository balanceRepository,
            VacationBalanceTransactionRepository transactionRepository,
            EmployeeValidationPort employeeValidationPort,
            Clock clock
    ) {
        this.balanceRepository = Objects.requireNonNull(balanceRepository, "balanceRepository no puede ser nulo");
        this.transactionRepository = Objects.requireNonNull(transactionRepository, "transactionRepository no puede ser nulo");
        this.employeeValidationPort = Objects.requireNonNull(employeeValidationPort, "employeeValidationPort no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    public EmployeeVacationBalance execute(
            UUID organizationId,
            UUID employeeId,
            int periodYear,
            BigDecimal totalDaysAllocated,
            String notes,
            UUID actorUserId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");

        if (!employeeValidationPort.isEmployeeActive(organizationId, employeeId)) {
            throw new EmployeeNotFoundException("Colaborador no encontrado o inactivo en la organización.");
        }

        if (balanceRepository.findByEmployeeAndYear(organizationId, employeeId, periodYear).isPresent()) {
            throw new DuplicateVacationBalanceException(
                    String.format("El colaborador ya tiene asignada una bolsa de vacaciones para el año %d.", periodYear)
            );
        }

        Instant now = clock.instant();

        EmployeeVacationBalance balance = EmployeeVacationBalance.create(
                organizationId,
                employeeId,
                periodYear,
                totalDaysAllocated,
                notes,
                actorUserId,
                now
        );

        EmployeeVacationBalance inserted = balanceRepository.insert(balance);

        VacationBalanceTransaction tx = VacationBalanceTransaction.create(
                organizationId,
                employeeId,
                inserted.getId(),
                periodYear,
                null,
                VacationTransactionType.ASIGNACION_INICIAL,
                inserted.getTotalDaysAllocated(),
                inserted,
                notes,
                actorUserId,
                now
        );
        transactionRepository.insert(tx);

        return inserted;
    }
}
