package com.turnoshift.openshift.application;

import com.turnoshift.openshift.domain.OpenShift;
import com.turnoshift.openshift.domain.OpenShiftClaim;
import com.turnoshift.openshift.domain.OpenShiftClaimConflictException;
import com.turnoshift.openshift.domain.OpenShiftClaimNotFoundException;
import com.turnoshift.openshift.domain.OpenShiftClaimStatus;
import com.turnoshift.openshift.domain.OpenShiftNotFoundException;
import com.turnoshift.openshift.domain.OpenShiftStatus;
import com.turnoshift.openshift.domain.OpenShiftValidationException;
import com.turnoshift.openshift.domain.ports.OpenShiftClaimRepository;
import com.turnoshift.openshift.domain.ports.OpenShiftRepository;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Service
public class RejectOpenShiftClaimUseCase {

    private final OpenShiftClaimRepository openShiftClaimRepository;
    private final OpenShiftRepository openShiftRepository;
    private final PlanningOperationalLockPort operationalLockPort;
    private final Clock clock;

    public RejectOpenShiftClaimUseCase(
            OpenShiftClaimRepository openShiftClaimRepository,
            OpenShiftRepository openShiftRepository,
            PlanningOperationalLockPort operationalLockPort,
            Clock clock
    ) {
        this.openShiftClaimRepository = Objects.requireNonNull(openShiftClaimRepository, "openShiftClaimRepository no puede ser nulo");
        this.openShiftRepository = Objects.requireNonNull(openShiftRepository, "openShiftRepository no puede ser nulo");
        this.operationalLockPort = Objects.requireNonNull(operationalLockPort, "operationalLockPort no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    @Transactional
    public OpenShiftClaimView execute(
            UUID organizationId,
            UUID actorUserId,
            String actorRole,
            UUID claimId,
            long expectedVersion,
            String rejectionReason
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");
        Objects.requireNonNull(actorRole, "actorRole no puede ser nulo");
        Objects.requireNonNull(claimId, "claimId no puede ser nulo");

        // 0. Candado operativo exclusivo por organización
        operationalLockPort.acquirePlanningLock(organizationId);

        if (!"SUPERVISOR".equalsIgnoreCase(actorRole) && !"ADMINISTRADOR".equalsIgnoreCase(actorRole)) {
            throw new AccessDeniedException("Solo supervisores o administradores pueden rechazar postulaciones.");
        }

        OpenShiftClaim claim = openShiftClaimRepository.findById(organizationId, claimId)
                .orElseThrow(() -> new OpenShiftClaimNotFoundException(claimId));

        if (claim.lockVersion() != expectedVersion) {
            throw new OpenShiftClaimConflictException(
                    "La versión esperada de la postulación (" + expectedVersion +
                    ") no coincide con la versión actual (" + claim.lockVersion() + ")"
            );
        }

        if (!claim.isPending()) {
            throw new OpenShiftClaimConflictException(
                    "Solo se pueden rechazar postulaciones en estado PENDIENTE (estado actual: " + claim.status() + ")"
            );
        }

        OpenShift shift = openShiftRepository.findById(organizationId, claim.openShiftId())
                .orElseThrow(() -> new OpenShiftNotFoundException(claim.openShiftId()));

        if (shift.status() != OpenShiftStatus.DISPONIBLE) {
            throw new OpenShiftClaimConflictException(
                    "No se puede rechazar una postulación para una oferta que ya no está disponible (estado actual: " + shift.status() + ")"
            );
        }

        Instant now = Instant.now(clock);
        if (shift.isExpired(now)) {
            throw new OpenShiftValidationException("No es posible gestionar postulaciones desde el inicio del turno inclusive.");
        }

        boolean updated = openShiftClaimRepository.updateStatusWithOptimisticLock(
                organizationId,
                claimId,
                OpenShiftClaimStatus.PENDIENTE,
                OpenShiftClaimStatus.RECHAZADA,
                null,
                rejectionReason,
                null,
                expectedVersion,
                now
        );

        if (!updated) {
            throw new OpenShiftClaimConflictException("La postulación ya no se encuentra en estado PENDIENTE o fue modificada concurrentemente.");
        }

        return openShiftClaimRepository.findViewById(organizationId, claimId)
                .orElseThrow(() -> new IllegalStateException("Error al recuperar la postulación rechazada"));
    }
}
