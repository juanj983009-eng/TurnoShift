package com.turnoshift.absence.application;

import com.turnoshift.absence.domain.AbsenceRequest;
import com.turnoshift.absence.domain.AbsenceRequestRepository;
import com.turnoshift.absence.domain.AbsenceRequestStatus;
import com.turnoshift.absence.domain.exceptions.AbsenceRequestConflictException;
import com.turnoshift.absence.domain.exceptions.AbsenceRequestNotFoundException;
import com.turnoshift.vacation.domain.EmployeeVacationBalance;
import com.turnoshift.vacation.domain.EmployeeVacationBalanceRepository;
import com.turnoshift.vacation.domain.VacationBalanceTransaction;
import com.turnoshift.vacation.domain.VacationBalanceTransactionRepository;
import com.turnoshift.vacation.domain.VacationRequestBreakdown;
import com.turnoshift.vacation.domain.VacationRequestBreakdownRepository;
import com.turnoshift.vacation.domain.VacationTransactionType;
import com.turnoshift.vacation.domain.exceptions.VacationBalanceNotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
@Transactional
public class CancelAbsenceRequestUseCase {

    private final AbsenceRequestRepository repository;
    private final Clock clock;
    private final EmployeeVacationBalanceRepository balanceRepository;
    private final VacationBalanceTransactionRepository transactionRepository;
    private final VacationRequestBreakdownRepository breakdownRepository;

    @Autowired
    public CancelAbsenceRequestUseCase(
            AbsenceRequestRepository repository,
            Clock clock,
            EmployeeVacationBalanceRepository balanceRepository,
            VacationBalanceTransactionRepository transactionRepository,
            VacationRequestBreakdownRepository breakdownRepository
    ) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
        this.balanceRepository = balanceRepository;
        this.transactionRepository = transactionRepository;
        this.breakdownRepository = breakdownRepository;
    }

    public CancelAbsenceRequestUseCase(AbsenceRequestRepository repository, Clock clock) {
        this(repository, clock, null, null, null);
    }

    public AbsenceRequest execute(UUID organizationId, UUID requestId, UUID actorEmployeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(requestId, "requestId no puede ser nulo");
        Objects.requireNonNull(actorEmployeeId, "actorEmployeeId no puede ser nulo");

        AbsenceRequest request = repository.findById(organizationId, requestId)
                .orElseThrow(() -> new AbsenceRequestNotFoundException("Solicitud de ausencia no encontrada."));

        if (!request.getEmployeeId().equals(actorEmployeeId)) {
            // Un colaborador solo puede retirar sus propias solicitudes
            throw new AbsenceRequestNotFoundException("Solicitud de ausencia no encontrada.");
        }

        if (request.getStatus() != AbsenceRequestStatus.PENDIENTE) {
            throw new AbsenceRequestConflictException(
                    "Solo se pueden retirar solicitudes en estado PENDIENTE. Estado actual: " + request.getStatus()
            );
        }

        long expectedLockVersion = request.getLockVersion();
        Instant now = clock.instant();

        // Si la solicitud cuenta con desglose de vacaciones, liberar la reserva exactamente una vez
        if (breakdownRepository != null && balanceRepository != null && transactionRepository != null) {
            List<VacationRequestBreakdown> breakdowns = breakdownRepository.findByAbsenceRequest(organizationId, requestId);

            if (!breakdowns.isEmpty()) {
                List<Integer> yearsAscending = breakdowns.stream()
                        .map(VacationRequestBreakdown::getPeriodYear)
                        .distinct()
                        .sorted()
                        .toList();

                List<EmployeeVacationBalance> lockedBalances = balanceRepository.findByEmployeeAndYearsWithLock(
                        organizationId, request.getEmployeeId(), yearsAscending
                );

                for (VacationRequestBreakdown bd : breakdowns) {
                    EmployeeVacationBalance balance = lockedBalances.stream()
                            .filter(b -> b.getPeriodYear() == bd.getPeriodYear())
                            .findFirst()
                            .orElseThrow(() -> new VacationBalanceNotFoundException(
                                    "No se encontró la bolsa para el período " + bd.getPeriodYear()
                            ));

                    UUID effectiveActorUserId = request.getCreatedByUserId();
                    long expectedBalLock = balance.getLockVersion();
                    balance.releaseReservation(bd.getDaysRequested(), effectiveActorUserId, now);
                    balanceRepository.update(balance, expectedBalLock);

                    VacationBalanceTransaction tx = VacationBalanceTransaction.create(
                            organizationId,
                            request.getEmployeeId(),
                            balance.getId(),
                            bd.getPeriodYear(),
                            requestId,
                            VacationTransactionType.LIBERACION_CANCELACION,
                            bd.getDaysRequested(),
                            balance,
                            "Retirada por el colaborador",
                            effectiveActorUserId,
                            now
                    );
                    transactionRepository.insert(tx);
                }
            }
        }

        request.cancel(now);
        return repository.update(request, expectedLockVersion);
    }
}
