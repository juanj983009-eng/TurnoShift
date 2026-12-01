package com.turnoshift.shiftdrop.application;

import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.shiftdrop.domain.InvalidShiftDropActionException;
import com.turnoshift.shiftdrop.domain.ShiftDropEvent;
import com.turnoshift.shiftdrop.domain.ShiftDropNotFoundException;
import com.turnoshift.shiftdrop.domain.ShiftDropRequest;
import com.turnoshift.shiftdrop.domain.ShiftDropSelfApprovalException;
import com.turnoshift.shiftdrop.domain.ShiftDropStatus;
import com.turnoshift.shiftdrop.domain.ports.ShiftDropClaimRepository;
import com.turnoshift.shiftdrop.domain.ports.ShiftDropRequestRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso: Rechazo integral de una solicitud de cesión por parte del supervisor o administrador.
 * Libera la reserva y descarta las postulaciones pendientes.
 */
@Service
public class RejectShiftDropRequestUseCase {

    private final ShiftDropRequestRepository shiftDropRequestRepository;
    private final ShiftDropClaimRepository shiftDropClaimRepository;
    private final PlanningOperationalLockPort operationalLockPort;
    private final Clock clock;

    @Autowired
    public RejectShiftDropRequestUseCase(
            ShiftDropRequestRepository shiftDropRequestRepository,
            ShiftDropClaimRepository shiftDropClaimRepository,
            PlanningOperationalLockPort operationalLockPort,
            Clock clock
    ) {
        this.shiftDropRequestRepository = Objects.requireNonNull(shiftDropRequestRepository, "shiftDropRequestRepository no puede ser nulo");
        this.shiftDropClaimRepository = Objects.requireNonNull(shiftDropClaimRepository, "shiftDropClaimRepository no puede ser nulo");
        this.operationalLockPort = Objects.requireNonNull(operationalLockPort, "operationalLockPort no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    @Transactional
    public ShiftDropRequest execute(
            UUID organizationId,
            UUID userId,
            String userRole,
            UUID supervisorEmployeeId,
            UUID dropId,
            String reasonNote
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(userId, "userId no puede ser nulo");
        Objects.requireNonNull(userRole, "userRole no puede ser nulo");
        Objects.requireNonNull(dropId, "dropId no puede ser nulo");

        if (!"SUPERVISOR".equalsIgnoreCase(userRole) && !"ADMINISTRADOR".equalsIgnoreCase(userRole)) {
            throw new AccessDeniedException("Solo supervisores o administradores pueden rechazar una solicitud de cesión");
        }

        operationalLockPort.acquirePlanningLock(organizationId);

        ShiftDropRequest drop = shiftDropRequestRepository.findById(organizationId, dropId)
                .orElseThrow(() -> new ShiftDropNotFoundException(dropId));

        if (supervisorEmployeeId != null && drop.isTitular(supervisorEmployeeId)) {
            throw new ShiftDropSelfApprovalException("El titular no puede resolver su propia solicitud de cesión como supervisor (RN-039)");
        }

        if (drop.status() != ShiftDropStatus.DISPONIBLE_EN_BOLSA) {
            throw new InvalidShiftDropActionException("Solo se pueden rechazar solicitudes en estado DISPONIBLE_EN_BOLSA (estado actual: " + drop.status() + ")");
        }

        Instant now = Instant.now(clock);
        String finalReason = (reasonNote != null && !reasonNote.isBlank()) ? reasonNote : "Rechazada por decisión del supervisor";
        ShiftDropRequest rejected = drop.reject(finalReason, now);

        int nextSeq = shiftDropRequestRepository.getNextEventSequenceNumber(organizationId, dropId);
        ShiftDropEvent event = new ShiftDropEvent(
                UUID.randomUUID(),
                organizationId,
                dropId,
                nextSeq,
                drop.status(),
                ShiftDropStatus.RECHAZADA,
                "USER",
                userId,
                null,
                "REJECTED_BY_SUPERVISOR",
                finalReason,
                UUID.randomUUID(),
                now
        );

        ShiftDropRequest updated = shiftDropRequestRepository.updateStatusWithOptimisticLock(rejected, true, event);

        // Descartar en lote las postulaciones que estaban pendientes
        shiftDropClaimRepository.discardAllPendingClaims(
                organizationId, dropId, "Cesión denegada por el supervisor: " + finalReason, now
        );

        return updated;
    }
}
