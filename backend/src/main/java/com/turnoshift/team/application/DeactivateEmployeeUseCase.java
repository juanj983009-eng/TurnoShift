package com.turnoshift.team.application;

import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.schedule.domain.ports.PublishedAssignmentCommitmentQueryPort;
import com.turnoshift.schedule.domain.ports.PublishedAssignmentConflictException;
import com.turnoshift.team.domain.DeactivationPreview;
import com.turnoshift.team.domain.Employee;
import com.turnoshift.team.domain.EmployeeNotFoundException;
import com.turnoshift.team.domain.EmployeeOptimisticLockException;
import com.turnoshift.team.domain.EmployeeRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
@Transactional
public class DeactivateEmployeeUseCase {

    private final EmployeeRepository employeeRepository;
    private final PlanningOperationalLockPort planningOperationalLockPort;
    private final PublishedAssignmentCommitmentQueryPort commitmentQueryPort;
    private final Clock clock;

    public DeactivateEmployeeUseCase(
            EmployeeRepository employeeRepository,
            PlanningOperationalLockPort planningOperationalLockPort,
            PublishedAssignmentCommitmentQueryPort commitmentQueryPort,
            Clock clock
    ) {
        this.employeeRepository = Objects.requireNonNull(employeeRepository, "employeeRepository no puede ser nulo");
        this.planningOperationalLockPort = Objects.requireNonNull(planningOperationalLockPort, "planningOperationalLockPort no puede ser nulo");
        this.commitmentQueryPort = Objects.requireNonNull(commitmentQueryPort, "commitmentQueryPort no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    public DeactivationPreview preview(UUID organizationId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        Employee existing = employeeRepository.findById(organizationId, employeeId)
                .orElseThrow(() -> new EmployeeNotFoundException(employeeId));

        boolean hasFutureAssignments = commitmentQueryPort.hasFuturePublishedAssignmentsForEmployee(
                organizationId, employeeId, clock.instant()
        );
        boolean canDeactivate = !hasFutureAssignments;
        List<String> blockers = hasFutureAssignments
                ? List.of("El colaborador tiene turnos publicados vigentes en el futuro.")
                : List.of();

        return new DeactivationPreview(existing.id(), existing.displayName(), canDeactivate, blockers);
    }

    public Employee execute(UUID organizationId, UUID employeeId, long expectedLockVersion) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        Employee existing = employeeRepository.findById(organizationId, employeeId)
                .orElseThrow(() -> new EmployeeNotFoundException(employeeId));

        if (existing.lockVersion() != expectedLockVersion) {
            throw new EmployeeOptimisticLockException(employeeId, expectedLockVersion);
        }

        // Idempotencia semántica: si ya está inactivo y la versión esperada es válida, no-op exitoso
        if (!existing.isActive()) {
            return existing;
        }

        // 1. Candado operativo exclusivo de planificación (Lock L2)
        planningOperationalLockPort.acquirePlanningLock(organizationId);

        // 2. Comprobar compromisos publicados vigentes en el futuro
        if (commitmentQueryPort.hasFuturePublishedAssignmentsForEmployee(organizationId, employeeId, clock.instant())) {
            throw new PublishedAssignmentConflictException(
                    "No se puede desactivar un colaborador con turnos publicados vigentes en el futuro. Debe modificarse o despublicarse primero el cuadrante afectado."
            );
        }

        Instant now = clock.instant();
        Employee candidate = existing.changeStatus(false, now);

        return employeeRepository.update(candidate, expectedLockVersion)
                .orElseThrow(() -> new EmployeeOptimisticLockException(employeeId, expectedLockVersion));
    }
}
