package com.turnoshift.shiftdrop.application;

import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.shiftdrop.domain.InvalidShiftDropActionException;
import com.turnoshift.shiftdrop.domain.ShiftDropEvent;
import com.turnoshift.shiftdrop.domain.ShiftDropNotFoundException;
import com.turnoshift.shiftdrop.domain.ShiftDropRequest;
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
 * Caso de uso: Retiro de una solicitud de cesión por parte del colaborador titular original.
 * Libera la reserva exclusiva de asignación y descarta las postulaciones pendientes.
 */
@Service
public class WithdrawShiftDropRequestUseCase {

    private final ShiftDropRequestRepository shiftDropRequestRepository;
    private final ShiftDropClaimRepository shiftDropClaimRepository;
    private final PlanningOperationalLockPort operationalLockPort;
    private final Clock clock;

    @Autowired
    public WithdrawShiftDropRequestUseCase(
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
            UUID titularEmployeeId,
            UUID dropId,
            String reasonNote
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(titularEmployeeId, "titularEmployeeId no puede ser nulo");
        Objects.requireNonNull(dropId, "dropId no puede ser nulo");

        operationalLockPort.acquirePlanningLock(organizationId);

        ShiftDropRequest drop = shiftDropRequestRepository.findById(organizationId, dropId)
                .orElseThrow(() -> new ShiftDropNotFoundException(dropId));

        if (!drop.isTitular(titularEmployeeId)) {
            throw new AccessDeniedException("Solo el colaborador titular original puede retirar la solicitud de cesión");
        }

        if (drop.status() != ShiftDropStatus.DISPONIBLE_EN_BOLSA) {
            throw new InvalidShiftDropActionException("Solo se pueden retirar solicitudes en estado DISPONIBLE_EN_BOLSA (estado actual: " + drop.status() + ")");
        }

        Instant now = Instant.now(clock);
        ShiftDropRequest withdrawn = drop.withdraw(reasonNote != null ? reasonNote : "Retirada voluntariamente por el titular", now);

        int nextSeq = shiftDropRequestRepository.getNextEventSequenceNumber(organizationId, dropId);
        ShiftDropEvent event = new ShiftDropEvent(
                UUID.randomUUID(),
                organizationId,
                dropId,
                nextSeq,
                drop.status(),
                ShiftDropStatus.RETIRADA,
                "USER",
                userId,
                null,
                "WITHDRAW",
                reasonNote != null ? reasonNote : "Cesión retirada por el titular",
                UUID.randomUUID(),
                now
        );

        ShiftDropRequest updated = shiftDropRequestRepository.updateStatusWithOptimisticLock(withdrawn, true, event);

        // Descartar en lote todas las postulaciones que estaban en PENDIENTE
        shiftDropClaimRepository.discardAllPendingClaims(
                organizationId, dropId, "Cesión retirada voluntariamente por el colaborador titular", now
        );

        return updated;
    }
}
