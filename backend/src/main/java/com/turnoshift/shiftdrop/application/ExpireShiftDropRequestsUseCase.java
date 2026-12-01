package com.turnoshift.shiftdrop.application;

import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.shiftdrop.domain.ShiftDropEvent;
import com.turnoshift.shiftdrop.domain.ShiftDropRequest;
import com.turnoshift.shiftdrop.domain.ShiftDropStatus;
import com.turnoshift.shiftdrop.domain.ports.ShiftDropClaimRepository;
import com.turnoshift.shiftdrop.domain.ports.ShiftDropRequestRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso: Expiración automática de solicitudes de cesión que alcanzaron su hora límite sin adjudicar.
 * Libera las reservas de asignación y descarta las postulaciones pendientes.
 */
@Service
public class ExpireShiftDropRequestsUseCase {

    private final ShiftDropRequestRepository shiftDropRequestRepository;
    private final ShiftDropClaimRepository shiftDropClaimRepository;
    private final PlanningOperationalLockPort operationalLockPort;
    private final Clock clock;

    @Autowired
    public ExpireShiftDropRequestsUseCase(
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
    public int execute(UUID organizationId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");

        operationalLockPort.acquirePlanningLock(organizationId);

        Instant now = Instant.now(clock);
        List<ShiftDropRequest> activeDrops = shiftDropRequestRepository.findAllByOrganization(
                organizationId, ShiftDropStatus.DISPONIBLE_EN_BOLSA
        );

        int count = 0;
        for (ShiftDropRequest drop : activeDrops) {
            if (drop.isExpired(now)) {
                ShiftDropRequest expired = drop.expire(now);
                int nextSeq = shiftDropRequestRepository.getNextEventSequenceNumber(organizationId, drop.id());
                ShiftDropEvent event = new ShiftDropEvent(
                        UUID.randomUUID(),
                        organizationId,
                        drop.id(),
                        nextSeq,
                        drop.status(),
                        ShiftDropStatus.VENCIDA,
                        "SYSTEM",
                        null,
                        "AUTO_EXPIRATION_JOB",
                        "EXPIRED",
                        "Vencida automáticamente por inicio del turno",
                        UUID.randomUUID(),
                        now
                );

                shiftDropRequestRepository.updateStatusWithOptimisticLock(expired, true, event);
                shiftDropClaimRepository.discardAllPendingClaims(
                        organizationId, drop.id(), "Vencida automáticamente por inicio del turno", now
                );
                count++;
            }
        }

        return count;
    }
}
