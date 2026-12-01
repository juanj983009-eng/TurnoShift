package com.turnoshift.swap.application;

import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.swap.domain.InvalidSwapActionException;
import com.turnoshift.swap.domain.SwapConflictException;
import com.turnoshift.swap.domain.SwapEvent;
import com.turnoshift.swap.domain.SwapNotFoundException;
import com.turnoshift.swap.domain.SwapRequest;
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
public class CancelSwapRequestUseCase {

    private final SwapRequestRepository swapRequestRepository;
    private final PlanningOperationalLockPort operationalLockPort;
    private final Clock clock;

    public CancelSwapRequestUseCase(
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
            UUID requesterUserId,
            UUID swapId,
            long expectedVersion,
            String reason,
            UUID correlationId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(requesterUserId, "requesterUserId no puede ser nulo");
        Objects.requireNonNull(swapId, "swapId no puede ser nulo");

        operationalLockPort.acquirePlanningLock(organizationId);

        SwapRequest swap = swapRequestRepository.findById(organizationId, swapId)
                .orElseThrow(() -> new SwapNotFoundException(swapId));

        if (swap.lockVersion() != expectedVersion) {
            throw new SwapConflictException("La versión esperada de la solicitud (" + expectedVersion +
                    ") no coincide con la versión actual (" + swap.lockVersion() + ")");
        }

        if (!swap.status().isPending()) {
            throw new InvalidSwapActionException("Solo se pueden cancelar solicitudes en estado pendiente (estado actual: " + swap.status() + ")");
        }

        if (!swap.requesterUserId().equals(requesterUserId)) {
            throw new InvalidSwapActionException("Solo el solicitante original puede cancelar la propuesta de intercambio");
        }

        Instant now = Instant.now(clock);
        SwapRequest cancelled = swap.cancel(requesterUserId, reason, now);

        List<SwapEvent> events = swapRequestRepository.findEventsBySwapId(organizationId, swapId);
        SwapEvent cancelEvent = new SwapEvent(
                UUID.randomUUID(), organizationId, swapId, events.size() + 1,
                swap.status(), SwapStatus.CANCELADA, "USER", requesterUserId, null,
                "CANCELLED_BY_REQUESTER", reason, correlationId != null ? correlationId : UUID.randomUUID(), now
        );

        return swapRequestRepository.updateStatusAtomic(cancelled, true, cancelEvent);
    }
}
