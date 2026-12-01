package com.turnoshift.absence.application;

import com.turnoshift.absence.domain.AbsenceRequest;
import com.turnoshift.absence.domain.AbsenceRequestRepository;
import com.turnoshift.absence.domain.exceptions.InvalidAbsenceRequestException;
import com.turnoshift.notification.application.SupervisorReviewNotificationService;
import com.turnoshift.notification.domain.NotificationType;
import com.turnoshift.unavailability.domain.EmployeeValidationPort;
import com.turnoshift.unavailability.domain.OrganizationTimezonePort;
import com.turnoshift.unavailability.domain.UnavailabilityReason;
import com.turnoshift.unavailability.domain.exceptions.EmployeeNotFoundException;
import com.turnoshift.vacation.domain.EmployeeVacationBalance;
import com.turnoshift.vacation.domain.EmployeeVacationBalanceRepository;
import com.turnoshift.vacation.domain.VacationBalanceTransaction;
import com.turnoshift.vacation.domain.VacationBalanceTransactionRepository;
import com.turnoshift.vacation.domain.VacationPeriodSplitEngine;
import com.turnoshift.vacation.domain.VacationPeriodSplitResult;
import com.turnoshift.vacation.domain.VacationRequestBreakdown;
import com.turnoshift.vacation.domain.VacationRequestBreakdownRepository;
import com.turnoshift.vacation.domain.VacationTransactionType;
import com.turnoshift.vacation.domain.exceptions.InsufficientVacationBalanceException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
@Transactional
public class CreateAbsenceRequestUseCase {

    private final AbsenceRequestRepository repository;
    private final EmployeeValidationPort employeeValidationPort;
    private final Clock clock;
    private final SupervisorReviewNotificationService notificationService;
    private final EmployeeVacationBalanceRepository balanceRepository;
    private final VacationBalanceTransactionRepository transactionRepository;
    private final VacationRequestBreakdownRepository breakdownRepository;
    private final VacationPeriodSplitEngine vacationPeriodSplitEngine;
    private final OrganizationTimezonePort organizationTimezonePort;

    @Autowired
    public CreateAbsenceRequestUseCase(
            AbsenceRequestRepository repository,
            EmployeeValidationPort employeeValidationPort,
            Clock clock,
            SupervisorReviewNotificationService notificationService,
            EmployeeVacationBalanceRepository balanceRepository,
            VacationBalanceTransactionRepository transactionRepository,
            VacationRequestBreakdownRepository breakdownRepository,
            VacationPeriodSplitEngine vacationPeriodSplitEngine,
            OrganizationTimezonePort organizationTimezonePort
    ) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
        this.employeeValidationPort = Objects.requireNonNull(employeeValidationPort, "employeeValidationPort no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
        this.notificationService = notificationService;
        this.balanceRepository = balanceRepository;
        this.transactionRepository = transactionRepository;
        this.breakdownRepository = breakdownRepository;
        this.vacationPeriodSplitEngine = vacationPeriodSplitEngine;
        this.organizationTimezonePort = organizationTimezonePort;
    }

    public CreateAbsenceRequestUseCase(
            AbsenceRequestRepository repository,
            EmployeeValidationPort employeeValidationPort,
            Clock clock
    ) {
        this(repository, employeeValidationPort, clock, null, null, null, null, null, null);
    }

    public CreateAbsenceRequestUseCase(
            AbsenceRequestRepository repository,
            EmployeeValidationPort employeeValidationPort,
            Clock clock,
            SupervisorReviewNotificationService notificationService
    ) {
        this(repository, employeeValidationPort, clock, notificationService, null, null, null, null, null);
    }

    public AbsenceRequest execute(
            UUID organizationId,
            UUID employeeId,
            Instant startsAt,
            Instant endsAt,
            String reasonCode,
            String explanation,
            UUID actorUserId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(startsAt, "startsAt no puede ser nulo");
        Objects.requireNonNull(endsAt, "endsAt no puede ser nulo");
        Objects.requireNonNull(reasonCode, "reasonCode no puede ser nulo");
        Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");

        if (!employeeValidationPort.isEmployeeActive(organizationId, employeeId)) {
            throw new EmployeeNotFoundException("Colaborador no encontrado o inactivo");
        }

        try {
            UnavailabilityReason.valueOf(reasonCode.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new InvalidAbsenceRequestException(
                    "El motivo '" + reasonCode + "' no pertenece al catálogo permitido (VACACIONES, PERMISO_PERSONAL, MEDICO, FORMACION, OTRO)."
            );
        }

        Instant now = clock.instant();
        boolean isVacations = "VACACIONES".equalsIgnoreCase(reasonCode.trim());

        Instant requestStartsAt = startsAt;
        Instant requestEndsAt = endsAt;
        VacationPeriodSplitResult splitResult = null;
        List<EmployeeVacationBalance> lockedBalances = null;

        // Si es solicitud de vacaciones y están disponibles los componentes del Bloque 4
        if (isVacations && balanceRepository != null && vacationPeriodSplitEngine != null && organizationTimezonePort != null) {
            ZoneId zoneId = organizationTimezonePort.resolveZoneId(organizationId);
            splitResult = vacationPeriodSplitEngine.split(startsAt, endsAt, zoneId);

            requestStartsAt = splitResult.planningStartsAt();
            requestEndsAt = splitResult.planningEndsAt();

            List<Integer> yearsAscending = splitResult.yearsAscending();

            // Bloquear las bolsas de vacaciones en orden ascendente por año
            lockedBalances = balanceRepository.findByEmployeeAndYearsWithLock(
                    organizationId, employeeId, yearsAscending
            );

            // Validar existencia de bolsa y saldo suficiente para todos los períodos involucrados
            for (Integer year : yearsAscending) {
                BigDecimal requiredDays = splitResult.daysByYear().get(year);
                Optional<EmployeeVacationBalance> balOpt = lockedBalances.stream()
                        .filter(b -> b.getPeriodYear() == year)
                        .findFirst();

                if (balOpt.isEmpty()) {
                    throw new InsufficientVacationBalanceException(
                            String.format("No existe bolsa de vacaciones para el período %d del colaborador.", year)
                    );
                }

                EmployeeVacationBalance balance = balOpt.get();
                if (balance.getAvailableDays().compareTo(requiredDays) < 0) {
                    throw new InsufficientVacationBalanceException(
                            String.format("Saldo insuficiente para reservar en el período %d: requerido %s días, disponible %s días.",
                                    year, requiredDays, balance.getAvailableDays())
                    );
                }
            }
        }

        // Crear la solicitud de ausencia
        AbsenceRequest request = AbsenceRequest.create(
                organizationId,
                employeeId,
                requestStartsAt,
                requestEndsAt,
                reasonCode,
                explanation,
                actorUserId,
                now
        );

        AbsenceRequest inserted = repository.insert(request);

        // Si es vacación, reservar saldo en cada período, actualizar bolsas, registrar ledger y desgloses
        if (isVacations && splitResult != null && lockedBalances != null && breakdownRepository != null && transactionRepository != null) {
            List<VacationRequestBreakdown> breakdowns = new ArrayList<>();

            for (Integer year : splitResult.yearsAscending()) {
                BigDecimal requiredDays = splitResult.daysByYear().get(year);
                EmployeeVacationBalance balance = lockedBalances.stream()
                        .filter(b -> b.getPeriodYear() == year)
                        .findFirst()
                        .orElseThrow();

                long expectedLockVersion = balance.getLockVersion();
                balance.reserve(requiredDays, actorUserId, now);
                balanceRepository.update(balance, expectedLockVersion);

                VacationBalanceTransaction tx = VacationBalanceTransaction.create(
                        organizationId,
                        employeeId,
                        balance.getId(),
                        year,
                        inserted.getId(),
                        VacationTransactionType.RESERVA_SOLICITUD,
                        requiredDays,
                        balance,
                        explanation,
                        actorUserId,
                        now
                );
                transactionRepository.insert(tx);

                breakdowns.add(VacationRequestBreakdown.of(
                        organizationId,
                        inserted.getId(),
                        employeeId,
                        balance.getId(),
                        year,
                        requiredDays
                ));
            }

            breakdownRepository.insertBatch(breakdowns);
        }

        if (notificationService != null) {
            notificationService.notifyReviewers(
                    organizationId,
                    NotificationType.SOLICITUD_AUSENCIA_CREADA,
                    inserted.getId(),
                    "Nueva solicitud de ausencia",
                    "Un colaborador ha solicitado una ausencia que requiere tu revisión.",
                    Set.of(),
                    null,
                    null,
                    null,
                    null,
                    now
                    );
        }

        return inserted;
    }
}
