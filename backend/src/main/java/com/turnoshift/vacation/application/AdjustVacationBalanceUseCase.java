package com.turnoshift.vacation.application;

import com.turnoshift.vacation.domain.EmployeeVacationBalance;
import com.turnoshift.vacation.domain.EmployeeVacationBalanceRepository;
import com.turnoshift.vacation.domain.VacationBalanceTransaction;
import com.turnoshift.vacation.domain.VacationBalanceTransactionRepository;
import com.turnoshift.vacation.domain.VacationTransactionType;
import com.turnoshift.vacation.domain.exceptions.InvalidVacationBalanceException;
import com.turnoshift.vacation.domain.exceptions.VacationBalanceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso: Ajuste administrativo de días de vacaciones por un Administrador.
 */
@Service
@Transactional
public class AdjustVacationBalanceUseCase {

    private final EmployeeVacationBalanceRepository balanceRepository;
    private final VacationBalanceTransactionRepository transactionRepository;
    private final Clock clock;

    public AdjustVacationBalanceUseCase(
            EmployeeVacationBalanceRepository balanceRepository,
            VacationBalanceTransactionRepository transactionRepository,
            Clock clock
    ) {
        this.balanceRepository = Objects.requireNonNull(balanceRepository, "balanceRepository no puede ser nulo");
        this.transactionRepository = Objects.requireNonNull(transactionRepository, "transactionRepository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    public EmployeeVacationBalance execute(
            UUID organizationId,
            UUID employeeId,
            int periodYear,
            BigDecimal newTotalAllocated,
            String adjustmentReason,
            UUID actorUserId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(newTotalAllocated, "newTotalAllocated no puede ser nulo");
        Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");

        if (adjustmentReason == null || adjustmentReason.isBlank()) {
            throw new InvalidVacationBalanceException("El motivo del ajuste administrativo es obligatorio.");
        }

        Instant now = clock.instant();

        // 1. Bloqueo pesimista de la fila del período dentro de la transacción
        EmployeeVacationBalance balance = balanceRepository.findByEmployeeAndYearWithLock(organizationId, employeeId, periodYear)
                .orElseThrow(() -> new VacationBalanceNotFoundException(
                        String.format("No existe una bolsa de vacaciones para el colaborador %s y el año %d.", employeeId, periodYear)
                ));

        long expectedLockVersion = balance.getLockVersion();
        BigDecimal previousAllocated = balance.getTotalDaysAllocated();

        // 2. Aplicar ajuste en la entidad de dominio (rechaza si nuevo total < días usados + pendientes)
        balance.adjustTotalDays(newTotalAllocated, adjustmentReason.trim(), actorUserId, now);

        // 3. Persistir actualización verificando versión
        EmployeeVacationBalance updated = balanceRepository.update(balance, expectedLockVersion);

        // 4. Asentar en el libro mayor inmutable con el delta y los saldos resultantes
        BigDecimal delta = updated.getTotalDaysAllocated().subtract(previousAllocated);

        VacationBalanceTransaction tx = VacationBalanceTransaction.create(
                organizationId,
                employeeId,
                updated.getId(),
                periodYear,
                null,
                VacationTransactionType.AJUSTE_ADMINISTRATIVO,
                delta,
                updated,
                adjustmentReason.trim(),
                actorUserId,
                now
        );
        transactionRepository.insert(tx);

        return updated;
    }
}
