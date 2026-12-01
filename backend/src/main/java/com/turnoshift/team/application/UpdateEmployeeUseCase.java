package com.turnoshift.team.application;

import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.schedule.domain.ports.PublishedAssignmentCommitmentQueryPort;
import com.turnoshift.schedule.domain.ports.PublishedAssignmentConflictException;
import com.turnoshift.team.domain.Employee;
import com.turnoshift.team.domain.EmployeeNotFoundException;
import com.turnoshift.team.domain.EmployeeOptimisticLockException;
import com.turnoshift.team.domain.EmployeeRepository;
import com.turnoshift.team.domain.Position;
import com.turnoshift.team.domain.PositionInactiveException;
import com.turnoshift.team.domain.PositionNotFoundException;
import com.turnoshift.team.domain.PositionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Service
@Transactional
public class UpdateEmployeeUseCase {

    private final EmployeeRepository employeeRepository;
    private final PositionRepository positionRepository;
    private final PlanningOperationalLockPort planningOperationalLockPort;
    private final PublishedAssignmentCommitmentQueryPort commitmentQueryPort;
    private final Clock clock;

    public UpdateEmployeeUseCase(
            EmployeeRepository employeeRepository,
            PositionRepository positionRepository,
            PlanningOperationalLockPort planningOperationalLockPort,
            PublishedAssignmentCommitmentQueryPort commitmentQueryPort,
            Clock clock
    ) {
        this.employeeRepository = Objects.requireNonNull(employeeRepository, "employeeRepository no puede ser nulo");
        this.positionRepository = Objects.requireNonNull(positionRepository, "positionRepository no puede ser nulo");
        this.planningOperationalLockPort = Objects.requireNonNull(planningOperationalLockPort, "planningOperationalLockPort no puede ser nulo");
        this.commitmentQueryPort = Objects.requireNonNull(commitmentQueryPort, "commitmentQueryPort no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    public Employee execute(
            UUID organizationId,
            UUID employeeId,
            String newDisplayName,
            UUID newPositionId,
            long expectedLockVersion
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        if (newDisplayName == null && newPositionId == null) {
            throw new IllegalArgumentException("Al menos displayName o positionId debe estar presente");
        }

        Employee existing = employeeRepository.findById(organizationId, employeeId)
                .orElseThrow(() -> new EmployeeNotFoundException(employeeId));

        if (existing.lockVersion() != expectedLockVersion) {
            throw new EmployeeOptimisticLockException(employeeId, expectedLockVersion);
        }

        UUID targetPositionId = existing.positionId();
        if (newPositionId != null && !newPositionId.equals(existing.positionId())) {
            // 1. Candado operativo exclusivo de planificación (Lock L2) únicamente si cambia positionId
            planningOperationalLockPort.acquirePlanningLock(organizationId);

            // 2. Comprobar compromisos publicados futuros con el puesto anterior
            if (commitmentQueryPort.hasFuturePublishedAssignmentsForEmployeeAndPosition(
                    organizationId, employeeId, existing.positionId(), clock.instant())) {
                throw new PublishedAssignmentConflictException(
                        "No se puede modificar el puesto principal de un colaborador que tiene turnos publicados vigentes asignados con dicho puesto."
                );
            }

            Position position = positionRepository.findById(organizationId, newPositionId)
                    .orElseThrow(() -> new PositionNotFoundException(newPositionId));

            if (!position.isActive()) {
                throw new PositionInactiveException(newPositionId);
            }
            targetPositionId = newPositionId;
        }

        String targetDisplayName = newDisplayName != null ? newDisplayName : existing.displayName();

        Instant now = clock.instant();
        Employee updatedCandidate = existing.update(targetDisplayName, targetPositionId, now);

        return employeeRepository.update(updatedCandidate, expectedLockVersion)
                .orElseThrow(() -> new EmployeeOptimisticLockException(employeeId, expectedLockVersion));
    }
}
