package com.turnoshift.unavailability.application;

import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.schedule.domain.ports.PublishedAssignmentCommitmentQueryPort;
import com.turnoshift.schedule.domain.ports.PublishedAssignmentConflictException;
import com.turnoshift.unavailability.domain.EmployeeUnavailability;
import com.turnoshift.unavailability.domain.EmployeeUnavailabilityRepository;
import com.turnoshift.unavailability.domain.RestrictedNote;
import com.turnoshift.unavailability.domain.TimeInterval;
import com.turnoshift.unavailability.domain.UnavailabilityReason;
import com.turnoshift.unavailability.domain.exceptions.PastIntervalModificationProhibitedException;
import com.turnoshift.unavailability.domain.exceptions.UnavailabilityAlreadyCancelledException;
import com.turnoshift.unavailability.domain.exceptions.UnavailabilityConcurrentModificationException;
import com.turnoshift.unavailability.domain.exceptions.UnavailabilityNotFoundException;

import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Transactional
public class UpdateUnavailabilityUseCase {

    private final EmployeeUnavailabilityRepository repository;
    private final PlanningOperationalLockPort planningOperationalLockPort;
    private final PublishedAssignmentCommitmentQueryPort commitmentQueryPort;
    private final Clock clock;

    public UpdateUnavailabilityUseCase(
            EmployeeUnavailabilityRepository repository,
            PlanningOperationalLockPort planningOperationalLockPort,
            PublishedAssignmentCommitmentQueryPort commitmentQueryPort,
            Clock clock
    ) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
        this.planningOperationalLockPort = Objects.requireNonNull(planningOperationalLockPort, "planningOperationalLockPort no puede ser nulo");
        this.commitmentQueryPort = Objects.requireNonNull(commitmentQueryPort, "commitmentQueryPort no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    public EmployeeUnavailability execute(
            UUID organizationId,
            UUID id,
            Instant newStartsAt,
            Instant newEndsAt,
            UnavailabilityReason newReason,
            String newRawNote,
            long expectedLockVersion
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(newStartsAt, "newStartsAt no puede ser nulo");
        Objects.requireNonNull(newEndsAt, "newEndsAt no puede ser nulo");

        Instant now = clock.instant();

        EmployeeUnavailability existing = repository.findById(organizationId, id)
                .orElseThrow(() -> new UnavailabilityNotFoundException("Indisponibilidad no encontrada"));

        if (existing.isCancelled()) {
            throw new UnavailabilityAlreadyCancelledException("No se puede modificar una indisponibilidad cancelada");
        }

        if (!existing.interval().startsAt().isAfter(now)) {
            throw new PastIntervalModificationProhibitedException("No se puede modificar una indisponibilidad que ya inició o finalizó");
        }

        if (!newStartsAt.isAfter(now)) {
            throw new PastIntervalModificationProhibitedException("El nuevo intervalo debe iniciar estrictamente en el futuro");
        }

        // 1. Candado operativo exclusivo de planificación (Lock L2)
        planningOperationalLockPort.acquirePlanningLock(organizationId);

        // 2. Comprobar solapamiento con turnos publicados vigentes
        List<PublishedShiftRecord> overlapping = commitmentQueryPort.findFuturePublishedAssignmentsOverlapping(
                organizationId, existing.employeeId(), newStartsAt, newEndsAt
        );
        if (!overlapping.isEmpty()) {
            throw new PublishedAssignmentConflictException(
                    "La indisponibilidad solicitada entra en conflicto con turnos ya publicados del colaborador. Debe modificarse primero la planificación oficial.",
                    overlapping
            );
        }

        TimeInterval newInterval = TimeInterval.of(newStartsAt, newEndsAt);
        RestrictedNote note = newRawNote != null ? RestrictedNote.of(newRawNote) : null;

        EmployeeUnavailability toUpdate = existing.update(newInterval, newReason, note, now);

        return repository.update(toUpdate, expectedLockVersion)
                .orElseThrow(() -> new UnavailabilityConcurrentModificationException("Conflicto de concurrencia optimista al modificar la indisponibilidad"));
    }
}
