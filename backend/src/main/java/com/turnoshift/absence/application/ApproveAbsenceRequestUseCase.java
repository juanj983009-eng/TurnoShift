package com.turnoshift.absence.application;

import com.turnoshift.absence.domain.AbsenceRequest;
import com.turnoshift.absence.domain.AbsenceRequestRepository;
import com.turnoshift.absence.domain.AbsenceRequestStatus;
import com.turnoshift.absence.domain.exceptions.AbsenceRequestConflictException;
import com.turnoshift.absence.domain.exceptions.AbsenceRequestNotFoundException;
import com.turnoshift.unavailability.application.CreateUnavailabilityUseCase;
import com.turnoshift.unavailability.domain.EmployeeUnavailability;
import com.turnoshift.unavailability.domain.UnavailabilityReason;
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
public class ApproveAbsenceRequestUseCase {

    private final AbsenceRequestRepository repository;
    private final CreateUnavailabilityUseCase createUnavailabilityUseCase;
    private final Clock clock;
    private final EmployeeVacationBalanceRepository balanceRepository;
    private final VacationBalanceTransactionRepository transactionRepository;
    private final VacationRequestBreakdownRepository breakdownRepository;

    @Autowired
    public ApproveAbsenceRequestUseCase(
            AbsenceRequestRepository repository,
            CreateUnavailabilityUseCase createUnavailabilityUseCase,
            Clock clock,
            EmployeeVacationBalanceRepository balanceRepository,
            VacationBalanceTransactionRepository transactionRepository,
            VacationRequestBreakdownRepository breakdownRepository
    ) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
        this.createUnavailabilityUseCase = Objects.requireNonNull(createUnavailabilityUseCase, "createUnavailabilityUseCase no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
        this.balanceRepository = balanceRepository;
        this.transactionRepository = transactionRepository;
        this.breakdownRepository = breakdownRepository;
    }

    public ApproveAbsenceRequestUseCase(
            AbsenceRequestRepository repository,
            CreateUnavailabilityUseCase createUnavailabilityUseCase,
            Clock clock
    ) {
        this(repository, createUnavailabilityUseCase, clock, null, null, null);
    }

    public AbsenceRequest execute(UUID organizationId, UUID requestId, String reviewComment, UUID reviewerUserId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(requestId, "requestId no puede ser nulo");
        Objects.requireNonNull(reviewerUserId, "reviewerUserId no puede ser nulo");

        AbsenceRequest request = repository.findById(organizationId, requestId)
                .orElseThrow(() -> new AbsenceRequestNotFoundException("Solicitud de ausencia no encontrada."));

        if (request.getStatus() != AbsenceRequestStatus.PENDIENTE) {
            throw new AbsenceRequestConflictException(
                    "Solo se pueden aprobar solicitudes en estado PENDIENTE. Estado actual: " + request.getStatus()
            );
        }

        long expectedLockVersion = request.getLockVersion();
        Instant now = clock.instant();

        UnavailabilityReason reason = UnavailabilityReason.valueOf(request.getReasonCode());

        // 1. Al aprobar, integra la ausencia con el mecanismo de indisponibilidades.
        // CreateUnavailabilityUseCase adquiere primero el candado operativo de planificación (L2)
        // y comprueba colisiones con turnos publicados vigentes.
        // Si hay conflicto, lanza PublishedAssignmentConflictException (HTTP 409), conservando
        // intacta la solicitud en estado PENDIENTE y su saldo reservado.
        EmployeeUnavailability unavailability = createUnavailabilityUseCase.execute(
                organizationId,
                request.getEmployeeId(),
                request.getStartsAt(),
                request.getEndsAt(),
                reason,
                request.getExplanation(),
                reviewerUserId
        );

        // 2. Si existen desgloses de vacaciones registrados, transferir saldo reservado a days_used
        // bloqueando las bolsas en orden ascendente por año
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

                    long expectedBalLock = balance.getLockVersion();
                    balance.consumeReservation(bd.getDaysRequested(), reviewerUserId, now);
                    balanceRepository.update(balance, expectedBalLock);

                    VacationBalanceTransaction tx = VacationBalanceTransaction.create(
                            organizationId,
                            request.getEmployeeId(),
                            balance.getId(),
                            bd.getPeriodYear(),
                            requestId,
                            VacationTransactionType.CONSUMO_APROBACION,
                            bd.getDaysRequested(),
                            balance,
                            reviewComment,
                            reviewerUserId,
                            now
                    );
                    transactionRepository.insert(tx);
                }
            }
        }

        request.approve(reviewerUserId, reviewComment, unavailability.id(), now);
        return repository.update(request, expectedLockVersion);
    }
}
