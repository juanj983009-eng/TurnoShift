package com.turnoshift.swap.application;

import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.swap.domain.InvalidSwapActionException;
import com.turnoshift.swap.domain.SwapConflictException;
import com.turnoshift.swap.domain.SwapEvent;
import com.turnoshift.swap.domain.SwapNotFoundException;
import com.turnoshift.swap.domain.SwapRequest;
import com.turnoshift.swap.domain.SwapSelfApprovalException;
import com.turnoshift.swap.domain.SwapStatus;
import com.turnoshift.swap.domain.ports.SwapRequestRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class RejectSwapRequestUseCase {

    private final SwapRequestRepository swapRequestRepository;
    private final PlanningOperationalLockPort operationalLockPort;
    private final Clock clock;

    public RejectSwapRequestUseCase(
            SwapRequestRepository swapRequestRepository,
            PlanningOperationalLockPort operationalLockPort,
            Clock clock
    ) {
        this.swapRequestRepository = Objects.requireNonNull(swapRequestRepository, "swapRequestRepository no puede ser nulo");
        this.operationalLockPort = Objects.requireNonNull(operationalLockPort, "operationalLockPort no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    @Transactional
    public SwapRequest execute(
            UUID organizationId,
            UUID actorUserId,
            String actorRole,
            UUID swapId,
            long expectedVersion,
            String reason,
            UUID correlationId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");
        Objects.requireNonNull(actorRole, "actorRole no puede ser nulo");
        Objects.requireNonNull(swapId, "swapId no puede ser nulo");

        operationalLockPort.acquirePlanningLock(organizationId);

        SwapRequest swap = swapRequestRepository.findById(organizationId, swapId)
                .orElseThrow(() -> new SwapNotFoundException(swapId));

        if (swap.lockVersion() != expectedVersion) {
            throw new SwapConflictException("La versión esperada de la solicitud (" + expectedVersion +
                    ") no coincide con la versión actual (" + swap.lockVersion() + ")");
        }

        if (!swap.status().isPending()) {
            throw new InvalidSwapActionException("Solo se pueden rechazar solicitudes en estado pendiente (estado actual: " + swap.status() + ")");
        }

        boolean isSupervisorOrAdmin = "SUPERVISOR".equalsIgnoreCase(actorRole) || "ADMINISTRADOR".equalsIgnoreCase(actorRole);

        if (swap.status() == SwapStatus.PENDIENTE_SUPERVISOR) {
            if (swap.isParticipant(actorUserId)) {
                throw new SwapSelfApprovalException("Un participante no puede resolver como supervisor su propia solicitud (RN-039)");
            }
            if (!isSupervisorOrAdmin) {
                throw new InvalidSwapActionException("Se requiere rol de SUPERVISOR o ADMINISTRADOR para rechazar en revisión");
            }
            if (reason == null || reason.isBlank()) {
                throw new InvalidSwapActionException("El motivo de rechazo por parte del supervisor es obligatorio (RN-048)");
            }
        } else if (swap.status() == SwapStatus.PENDIENTE_COMPANERO) {
            if (!swap.recipientUserId().equals(actorUserId)) {
                throw new InvalidSwapActionException("Solo el destinatario puede rechazar la solicitud en estado PENDIENTE_COMPANERO");
            }
        }

        Instant now = Instant.now(clock);
        SwapRequest rejected = swap.reject(actorUserId, isSupervisorOrAdmin, reason, now);

        List<SwapEvent> events = swapRequestRepository.findEventsBySwapId(organizationId, swapId);
        String reasonCode = swap.status() == SwapStatus.PENDIENTE_SUPERVISOR ? "REJECTED_BY_SUPERVISOR" : "REJECTED_BY_PEER";
        SwapEvent rejectEvent = new SwapEvent(
                UUID.randomUUID(), organizationId, swapId, events.size() + 1,
                swap.status(), SwapStatus.RECHAZADA, "USER", actorUserId, null,
                reasonCode, reason, correlationId != null ? correlationId : UUID.randomUUID(), now
        );

        return swapRequestRepository.updateStatusAtomic(rejected, true, rejectEvent);
    }
}
